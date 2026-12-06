import { createHash, randomBytes } from "node:crypto";
import type express from "express";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";

type Store = {
  set(key:string,value:string,options:{EX:number;NX:boolean}): Promise<unknown>;
  get(key:string): Promise<string|null>;
  eval(script:string,options:{keys:string[];arguments:string[]}): Promise<unknown>;
};
const KEY = "cutvideo:meta-inbox:v1:";
const TTL = 600;
const CODE = /^[A-Za-z0-9_-]{22}$/;
const SECRET = /^[A-Za-z0-9_-]{43}$/;
const hash = (v:string) => createHash("sha256").update(v).digest("hex");
const id = z.string().regex(/^[A-Za-z0-9_-]{1,100}$/);
const byteLimit = 64000;
const entry = z.object({
  id, platform:z.enum(["YouTube","TikTok","Instagram","Facebook","X"]),
  title:z.string().min(1).max(400), description:z.string().max(400).default(""), tags:z.string().max(400).default(""),
  date:z.string().regex(/^(?:|\d{4}-\d{2}-\d{2}T\d{2}:\d{2})$/).default(""),
}).strict().refine(e=>{
  const compact=[e.title,e.description,e.tags].map(p=>p.trim()).filter(Boolean).join(" ");
  if(!compact||Array.from(compact).length>100)return false;
  if(!e.date)return true;
  const parsed=new Date(e.date+"Z");
  return Number.isFinite(parsed.getTime())&&parsed.toISOString().slice(0,16)===e.date;
});
const project = z.object({
  id, name:z.string().trim().min(1).max(160), topic:z.string().max(400).default(""),
  items:z.array(entry).min(1).max(50),
}).strict().refine(p=>new Set(p.items.map(e=>e.id)).size===p.items.length);
const projects = z.array(project).min(1).max(8).refine(p=>new Set(p.map(x=>x.id)).size===p.length);
const bang = (v:unknown)=>typeof v==="string"?v:"";
const auth = (req:express.Request)=>req.get("authorization")?.match(/^Bearer ([A-Za-z0-9_-]+)$/i)?.[1]??"";
const claim = `
local raw=redis.call('GET',KEYS[1])
if not raw then return 'expired' end
local row=cjson.decode(raw)
if row.state~='waiting' then
 if row.digest==ARGV[1] then return row.state end
 return 'used'
end
row.state='queued';row.digest=ARGV[1];row.payload=cjson.decode(ARGV[2])
redis.call('SET',KEYS[1],cjson.encode(row),'KEEPTTL')
return 'queued'`;
const received = `
local raw=redis.call('GET',KEYS[1])
if not raw then return 'expired' end
local row=cjson.decode(raw)
if row.deviceHash~=ARGV[1] then return 'denied' end
if row.state=='applied' then return 'applied' end
if row.state~='queued' then return 'waiting' end
row.state='applied';row.payload=nil
redis.call('SET',KEYS[1],cjson.encode(row),'KEEPTTL')
return 'applied'`;
function statusReply(status:string) {
  const labels:Record<string,string>={
    waiting:"Le téléphone attend encore le lot.",
    queued:"Lot en attente de confirmation par Cut Vidéo. Ne pas annoncer un import terminé.",
    applied:"Dossiers et métas enregistrés dans Cut Vidéo.",
    expired:"Code expiré ou introuvable. Demande à ouvrir un nouveau code dans Méta.",
    used:"Ce code a déjà servi pour un autre lot.",
  };
  return {structuredContent:{status,device_confirmed:status==="applied"},
    content:[{type:"text" as const,text:labels[status]??"Méta indisponible."}],
    isError:status==="expired"||status==="used"||!(status in labels)};
}
export function registerMetaTools(server:McpServer,getStore:()=>Promise<Store>) {
  server.registerTool("ajouter_dossiers_meta",{
    title:"Ajouter des dossiers dans Méta",
    description:"Avant envoi, le propriétaire ouvre Méta → Recevoir de ChatGPT et donne le code éphémère. Ajoute les dossiers et métas dans l’application Android appairée, sans toucher aux validations existantes ni à la programmation. En attente ne veut pas dire enregistré.",
    inputSchema:{code:z.string().regex(CODE),projects},
    annotations:{readOnlyHint:false,destructiveHint:false,idempotentHint:true,openWorldHint:false},
  },async({code,projects:input})=>{
    const payload=JSON.stringify({version:1,projects:input.map(p=>({...p,limit:100,items:p.items.map(e=>({...e,status:"à préparer"}))}))});
    if(Buffer.byteLength(payload)>byteLimit) return statusReply("invalid");
    const client=await getStore();
    return statusReply(String(await client.eval(claim,{keys:[KEY+hash(code)],arguments:[hash(payload),payload]})));
  });
  server.registerTool("verifier_reception_meta",{
    title:"Vérifier la réception des dossiers Méta",
    description:"Vérifie uniquement l’accusé de réception Android lié au code du lot, sans exposer de projet ni de validation.",
    inputSchema:{code:z.string().regex(CODE)},
    annotations:{readOnlyHint:true,destructiveHint:false,idempotentHint:true,openWorldHint:false},
  },async({code})=>{
    const raw=await (await getStore()).get(KEY+hash(code));
    return statusReply(raw?String(JSON.parse(raw).state):"expired");
  });
}
export function registerMetaRoutes(app:express.Express,getStore:()=>Promise<Store>,deviceAuthorized:(req:express.Request)=>Promise<boolean>) {
  app.post("/api/meta-inbox/open",async(req,res)=>{
    res.set("Cache-Control","no-store");
    if(!(await deviceAuthorized(req))){res.status(401).json({status:"denied"});return;}
    const store=await getStore();
    const code=randomBytes(16).toString("base64url"),secret=randomBytes(32).toString("base64url");
    const result=await store.set(KEY+hash(code),JSON.stringify({deviceHash:hash(secret),state:"waiting"}),{EX:TTL,NX:true});
    if(result!=="OK"){res.status(503).json({status:"retry"});return;}
    res.json({code,secret,ttl_seconds:TTL,status:"waiting"});
  });
  app.post("/api/meta-inbox/take",async(req,res)=>{
    res.set("Cache-Control","no-store");
    const code=bang(req.body?.code),secret=auth(req);
    if(!CODE.test(code)||!SECRET.test(secret)){res.status(403).json({status:"denied"});return;}
    const raw=await (await getStore()).get(KEY+hash(code));
    if(!raw){res.status(404).json({status:"expired"});return;}
    const row=JSON.parse(raw);
    if(row.deviceHash!==hash(secret)){res.status(403).json({status:"denied"});return;}
    res.json({status:row.state,...(row.state==="queued"?{pack:row.payload}:{})});
  });
  app.post("/api/meta-inbox/ack",async(req,res)=>{
    res.set("Cache-Control","no-store");
    const code=bang(req.body?.code),secret=auth(req);
    if(!CODE.test(code)||!SECRET.test(secret)){res.status(403).json({status:"denied"});return;}
    const status=String(await (await getStore()).eval(received,{keys:[KEY+hash(code)],arguments:[hash(secret)]}));
    if(status!=="applied"){res.status(status==="expired"?404:403).json({status});return;}
    res.json({status});
  });
}
