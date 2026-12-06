import { test } from "node:test";
import assert from "node:assert/strict";
import express from "express";
import type { AddressInfo } from "node:net";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import {registerMetaRoutes,registerMetaTools} from "../src/meta_inbox.js";

test("isolated app-authorized inbox: queue, read, acknowledge, retry", async (t)=>{
  const records = new Map<string,string>();
  const db={
    async set(k:string,v:string,options:{EX:number;NX:boolean}) {
      assert.equal(options.EX,600);assert.equal(options.NX,true);
      if(records.has(k))return null;
      records.set(k,v);return "OK";
    },
    async get(k:string){return records.get(k)??null;},
    async eval(script:string,o:{keys:string[];arguments:string[]}){
      const k=o.keys[0],args=o.arguments,raw=records.get(k);
      assert.match(script,/KEEPTTL/);
      if(!raw)return "expired";
      const r=JSON.parse(raw);
      if(script.includes("row.payload=nil")){
        if(r.deviceHash!==args[0])return "denied";
        if(r.state==="applied")return "applied";
        if(r.state!=="queued")return "waiting";
        r.state="applied";delete r.payload;records.set(k,JSON.stringify(r));return "applied";
      }
      if(r.state!=="waiting")return r.digest===args[0]?r.state:"used";
      r.state="queued";r.digest=args[0];r.payload=JSON.parse(args[1]);records.set(k,JSON.stringify(r));return "queued";
    }
  };
  const handlers:Record<string,(x:any)=>Promise<any>>={},schemas:Record<string,any>={};
  const m={registerTool(n:string,s:any,fn:(x:any)=>Promise<any>){handlers[n]=fn;schemas[n]=s.inputSchema;}};
  registerMetaTools(m as unknown as McpServer,async()=>db);
  const a=express();a.use(express.json());registerMetaRoutes(a,async()=>db,async r=>r.get("authorization")==="Bearer OWNER-TEST");
  const server=a.listen(0,"127.0.0.1");await new Promise<void>(resolve=>server.once("listening",resolve));t.after(()=>server.close());
  const base="http://127.0.0.1:"+(server.address() as AddressInfo).port;
  const call=(op:string,token="",body:unknown={})=>fetch(base+"/api/meta-inbox/"+op,
    {method:"POST",headers:{"content-type":"application/json","authorization":"Bearer "+token},body:JSON.stringify(body)});
  assert.equal((await call("open")).status,401);
  const open=await call("open","OWNER-TEST");assert.equal(open.status,200);
  const {code,secret}=await open.json() as {code:string;secret:string};
  assert.match(code,/^[\w-]{22}$/);assert.match(secret,/^[\w-]{43}$/);
  assert.notEqual(secret,code);
  const submit=handlers.ajouter_dossiers_meta, status=handlers.verifier_reception_meta;
  const entry={id:"dalton-1",platform:"YouTube",title:"Les Dalton | Le Far West pose le décor.",tags:"#LesDalton #RapFR",date:"2026-12-09T18:00",description:""};
  const input={code,projects:[{id:"dalton",name:"Les Dalton",topic:"",items:[entry]}]};
  assert.equal(schemas.ajouter_dossiers_meta.projects.safeParse(input.projects).success,true);
  assert.equal(schemas.ajouter_dossiers_meta.projects.safeParse([{...input.projects[0],items:[{...entry,shared:{youtubeCHK:true}}]}]).success,false);
  assert.equal(schemas.ajouter_dossiers_meta.projects.safeParse([{...input.projects[0],items:[{...entry,title:"x".repeat(101)}]}]).success,false);
  assert.equal((await status({code})).structuredContent.status,"waiting");
  assert.equal((await submit(input)).structuredContent.status,"queued");
  assert.equal((await submit(input)).structuredContent.status,"queued");
  assert.equal((await submit({...input,projects:[{...input.projects[0],name:"Autre dossier"}]})).structuredContent.status,"used");
  assert.equal((await call("take","x".repeat(43),{code})).status,403);
  assert.equal((await call("ack","x".repeat(43),{code})).status,403);
  const pulled=await (await call("take",secret,{code})).json() as any;
  assert.equal(pulled.pack.projects[0].items[0].status,"à préparer");
  assert.equal(pulled.pack.projects[0].items[0].shared,undefined);
  assert.equal((await status({code})).structuredContent.device_confirmed,false);
  assert.equal((await call("ack",secret,{code})).status,200);
  assert.equal((await (await call("take",secret,{code})).json() as any).pack,undefined);
  assert.equal((await status({code})).structuredContent.device_confirmed,true);
  assert.equal((await submit(input)).structuredContent.status,"applied");
  records.clear();assert.equal((await status({code})).structuredContent.status,"expired");
});
