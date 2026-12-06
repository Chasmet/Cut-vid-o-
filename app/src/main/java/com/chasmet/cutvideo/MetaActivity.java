package com.chasmet.cutvideo;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native, offline workspace; nothing here schedules or publishes to a social account. */
public final class MetaActivity extends AppCompatActivity {
    private static final String KEY=MetaInbox.BOOK_KEY;
    private String observed;
    private final android.os.Handler inboxHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable inboxTick=new Runnable(){
        @Override public void run(){MetaInbox.pollAsync(MetaActivity.this);inboxHandler.postDelayed(this,5000L);}
    };
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private ActivityResultLauncher<String[]> importer;
    private ActivityResultLauncher<String> exporter;
    private SharedPreferences prefs;
    private MetaBook book;
    private LinearLayout surface, content;
    private TextView heading, state;
    private ScrollView scroll;
    private String folderId;
    private boolean readable=true;
    private boolean sheetShowing;
    private static final DateTimeFormatter SHARE_STAMP=new DateTimeFormatterBuilder().appendInstant(3).toFormatter();
    private final DateTimeFormatter displayDate=DateTimeFormatter.ofPattern("EEE d MMM yyyy 'à' HH:mm",Locale.FRANCE);

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs=MetaInbox.book(this);
        try { observed=prefs.getString(KEY,null); book=observed==null?new MetaBook():MetaBook.read(observed); }
        catch(Exception ex){book=new MetaBook();readable=false;}
        if(saved!=null)folderId=saved.getString("folder");
        importer=registerForActivityResult(new ActivityResultContracts.OpenDocument(),this::readImport);
        exporter=registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"),this::writeExport);
        surface=column();
        surface.setBackgroundColor(getColor(R.color.background));
        ViewCompat.setOnApplyWindowInsetsListener(surface,(v,w)->{
            Insets inset=w.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
            v.setPadding(inset.left,inset.top,inset.right,inset.bottom);return w;
        });
        LinearLayout header=row();
        header.setPadding(dp(12),dp(8),dp(12),dp(2));
        Button back=button("Retour",this::goBack);
        header.addView(back);
        heading=text("Méta",25,true);heading.setPadding(dp(12),dp(5),dp(4),dp(4));
        header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        surface.addView(header);
        state=text(readable?"Sauvegarde automatique sur ce téléphone.":"Sauvegarde illisible. Le fichier d’origine est conservé.",14,false);
        state.setTextColor(getColor(R.color.text_secondary));
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        state.setPadding(dp(18),0,dp(18),dp(8));
        surface.addView(state);
        scroll=new ScrollView(this);scroll.setFillViewport(true);
        content=column();content.setPadding(dp(16),dp(5),dp(16),dp(24));
        scroll.addView(content);
        surface.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(surface);
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){goBack();}
        });
        render(false);
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener receiver=(prefs,key)->{
        if(!KEY.equals(key)||isFinishing()||isDestroyed())return;
        String raw=prefs.getString(KEY,null);
        if(java.util.Objects.equals(raw,observed))return;
        try{
            book=raw==null?new MetaBook():MetaBook.read(raw);observed=raw;
            state.setText("Dossiers Méta reçus et enregistrés ✓");render(true);
        }catch(Exception ignored){}
    };
    @Override protected void onResume(){
        super.onResume();prefs.registerOnSharedPreferenceChangeListener(receiver);receiver.onSharedPreferenceChanged(prefs,KEY);inboxHandler.post(inboxTick);
    }
    @Override protected void onPause(){
        inboxHandler.removeCallbacks(inboxTick);prefs.unregisterOnSharedPreferenceChangeListener(receiver);super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("folder",folderId);}
    @Override protected void onDestroy(){io.shutdown();super.onDestroy();}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(android.view.Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String label,int size,boolean bold){
        TextView t=new TextView(this);t.setText(label);t.setTextSize(size);t.setTextColor(getColor(R.color.white));
        if(bold)t.setTypeface(t.getTypeface(),android.graphics.Typeface.BOLD);
        return t;
    }
    private Button button(String label,Runnable click){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setMinHeight(dp(48));b.setOnClickListener(v->click.run());return b;
    }
    private void action(String label,Runnable click){content.addView(button(label,click));}
    private void spacer(LinearLayout parent,int n){parent.addView(new View(this),new LinearLayout.LayoutParams(1,dp(n)));}
    private LinearLayout card(){
        LinearLayout box=column();box.setPadding(dp(14),dp(12),dp(14),dp(12));box.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp);
        return box;
    }
    private void goBack(){
        if(folderId!=null){folderId=null;render(false);}else finish();
    }
    private boolean commit(MetaBook draft){
        if(!readable)return false;
        try {
            String json=draft.json();
            MetaBook checked=MetaBook.read(json);
            synchronized(MetaInbox.BOOK_LOCK) {
                if(!java.util.Objects.equals(observed,prefs.getString(KEY,null))){
                    state.setText("Dossiers reçus en même temps. Réessaie pour ne rien écraser.");return false;
                }
                String previous=observed;observed=json;
                if(!prefs.edit().putString(KEY,json).commit()){observed=previous;throw new IllegalStateException();}
                book=checked;
            }
            state.setText("Sauvegardé sur ce téléphone ✓");return true;
        }catch(Exception ex){state.setText("Sauvegarde impossible. Tes données précédentes sont intactes.");return false;}
    }
    private MetaBook draft(){
        try{return MetaBook.read(book.json());}catch(Exception ex){throw new IllegalStateException(ex);}
    }
    private void render(boolean keepScroll){
        int y=keepScroll?scroll.getScrollY():0;content.removeAllViews();
        MetaBook.Folder folder=book.find(folderId);
        heading.setText(folder==null?"Méta":folder.name());
        if(!readable){content.addView(text("Impossible de lire la sauvegarde. Aucun changement n’a été écrit.",16,false));return;}
        if(folder==null){
            folderId=null;
            action("Nouveau dossier",()->folderDialog(null));
            action("Recevoir de ChatGPT",()->MetaInbox.enable(this,(code,error)->{
                if(isFinishing()||isDestroyed())return;
                if(error!=null){state.setText(error);return;}
                new AlertDialog.Builder(this).setTitle("Autoriser un lot Méta")
                    .setMessage("Envoie ce code à ChatGPT dans ta conversation privée. Il autorise un seul lot pendant 10 minutes maximum, sans publication et sans modification des validations existantes.\n\n"+code)
                    .setNegativeButton("Fermer",null).setPositiveButton("Copier le code",(d,w)->{
                        ClipboardManager cb=getSystemService(ClipboardManager.class);
                        if(cb!=null){
                            ClipData clip=ClipData.newPlainText("Code temporaire Méta",code);
                            android.os.PersistableBundle privacy=new android.os.PersistableBundle();
                            privacy.putBoolean("android.content.extra.IS_SENSITIVE",true);
                            clip.getDescription().setExtras(privacy);cb.setPrimaryClip(clip);
                        }
                    }).show();
            }));
            action("Importer un dossier JSON",()->importer.launch(new String[]{"application/json","text/plain","application/octet-stream"}));
            if(!book.folders.isEmpty())action("Tout exporter",()->exporter.launch("cut-video-meta.json"));
            spacer(content,10);
            if(book.folders.isEmpty())content.addView(text("Crée un dossier par morceau, ou importe les projets de Sync 30 Meta Studio.",16,false));
            for(MetaBook.Folder f:book.folders){
                LinearLayout box=card();
                box.addView(text(f.name(),20,true));
                long checked=f.items().stream().filter(MetaBook.Entry::validated).count();
                box.addView(text(checked+" / "+f.items().size()+" validées",14,false));
                box.addView(button("Ouvrir "+f.name(),()->{folderId=f.id();render(false);}));
            }
        }else{
            action("Ajouter une méta",()->entryDialog(folder,null));
            action("Renommer le dossier",()->folderDialog(folder));
            if(!folder.items().isEmpty())action("Copier toutes les métas",()->copy(String.join("\n\n",folder.items().stream().map(MetaBook.Entry::text).collect(java.util.stream.Collectors.toList()))));
            spacer(content,8);
            for(int index=0;index<folder.items().size();index++)entryCard(folder,folder.items().get(index),index+1);
        }
        scroll.post(()->scroll.scrollTo(0,y));
    }
    private void entryCard(MetaBook.Folder f,MetaBook.Entry e,int videoNumber){
        LinearLayout box=card();
        // This position is a display-only locator. Entry IDs, stored metadata and copy text stay unchanged.
        TextView number=text(getString(R.string.meta_video_number,videoNumber),19,true);
        number.setTextColor(getColor(R.color.teal));
        ViewCompat.setAccessibilityHeading(number,true);
        box.addView(number);
        spacer(box,3);
        String when=e.date().isEmpty()?"Sans date":displayDate.format(LocalDateTime.parse(e.date()))+" · Paris";
        box.addView(text(when+" · "+e.platform(),15,true));
        spacer(box,5);
        TextView caption=text(e.text(),17,false);caption.setTextIsSelectable(true);box.addView(caption);
        int n=MetaBook.count(e.text());
        TextView length=text(n+" / "+f.limit()+" caractères",13,false);
        length.setTextColor(getColor(n>f.limit()?R.color.danger:R.color.text_secondary));
        box.addView(length);
        box.addView(button("Copier la méta",()->copy(e.text())));
        CheckBox valid=check("Validé",e.validated());
        box.addView(valid);
        valid.setOnClickListener(v->{
            if(!mutate(f.id(),e.id(),item->item.validation(valid.isChecked())))valid.setChecked(!valid.isChecked());
        });
        spacer(box,5);
        box.addView(text("Partagé sur",15,true));
        for(int i=0;i<MetaBook.SHARE_KEYS.length;i++){
            String k=MetaBook.SHARE_KEYS[i];
            CheckBox share=check(MetaBook.SHARE_LABELS[i],e.shared().has(k));
            box.addView(share);
            share.setOnClickListener(v->{
                if(!mutate(f.id(),e.id(),item->item.shared(k,share.isChecked(),SHARE_STAMP.format(Instant.now()))))share.setChecked(!share.isChecked());
            });
        }
        box.addView(button("Modifier",()->{MetaBook.Entry latest=findEntry(book.find(f.id()),e.id());if(latest!=null)entryDialog(book.find(f.id()),latest);}));
        box.addView(button("Supprimer cette méta",()->new AlertDialog.Builder(this).setTitle("Supprimer cette méta ?")
          .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(d,w)->{
              MetaBook draft=draft();draft.find(f.id()).items().removeIf(x->x.id().equals(e.id()));if(commit(draft))render(true);
          }).show()));
    }
    private CheckBox check(String label,boolean checked){
        CheckBox c=new CheckBox(this);c.setText(label);c.setMinHeight(dp(48));c.setChecked(checked);return c;
    }
    private MetaBook.Entry findEntry(MetaBook.Folder folder,String id){
        if(folder!=null)for(MetaBook.Entry item:folder.items())if(item.id().equals(id))return item;return null;
    }
    private interface Edit { MetaBook.Entry apply(MetaBook.Entry old) throws Exception; }
    private boolean mutate(String folder,String id,Edit edit){
        try{
            MetaBook d=draft(); List<MetaBook.Entry> entries=d.find(folder).items();
            for(int i=0;i<entries.size();i++)if(entries.get(i).id().equals(id)){entries.set(i,edit.apply(entries.get(i)));return commit(d);}
        }catch(Exception ignored){}
        return false;
    }
    private void copy(String value){
        ClipboardManager cb=getSystemService(ClipboardManager.class);
        if(cb!=null)cb.setPrimaryClip(ClipData.newPlainText("Méta",value));
        if(android.os.Build.VERSION.SDK_INT<33)Toast.makeText(this,"Méta copiée.",Toast.LENGTH_SHORT).show();
    }
    private LinearLayout form(){LinearLayout form=column();form.setPadding(dp(20),dp(4),dp(20),dp(6));return form;}
    private EditText field(LinearLayout form,String label,String initial,boolean multi){
        TextView name=text(label,14,true);form.addView(name);
        EditText input=new EditText(this);input.setId(View.generateViewId());name.setLabelFor(input.getId());input.setText(initial);
        input.setInputType(InputType.TYPE_CLASS_TEXT|(multi?InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES:0));
        input.setSingleLine(!multi);
        if(multi)input.setMinLines(3);
        form.addView(input);return input;
    }
    private void folderDialog(MetaBook.Folder old){
        LinearLayout form=form();EditText name=field(form,"Nom du dossier",old==null?"":old.name(),false);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle(old==null?"Nouveau dossier":"Renommer le dossier").setView(form)
            .setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",null).create();
        dlg.setOnShowListener(x->dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=name.getText().toString().trim();if(value.isEmpty()||MetaBook.count(value)>160){name.setError("Saisis un nom de 1 à 160 caractères.");return;}
            MetaBook d=draft();String id=old==null?MetaBook.uid():old.id();
            if(old==null)d.folders.add(new MetaBook.Folder(id,value,"",100,new ArrayList<>()));
            else{
                MetaBook.Folder f=d.find(id);int at=d.folders.indexOf(f);
                if(at<0)return;
                d.folders.set(at,new MetaBook.Folder(id,value,f.topic(),f.limit(),f.items()));
            }
            if(commit(d)){folderId=id;dlg.dismiss();render(false);}
        }));
        dlg.show();
    }
    private void entryDialog(MetaBook.Folder f,MetaBook.Entry old){
        LinearLayout form=form();EditText input=field(form,"Texte à copier",old==null?"":old.text(),true);
        TextView counter=text("",14,false);form.addView(counter);
        Runnable recount=()->{int n=MetaBook.count(input.getText().toString().trim());counter.setText(n+" / "+f.limit()+" caractères");counter.setTextColor(getColor(n>f.limit()?R.color.danger:R.color.text_secondary));};
        input.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){recount.run();}
            @Override public void afterTextChanged(Editable e){}
        });recount.run();
        TextView networkLabel=text("Réseau",14,true);form.addView(networkLabel);
        Spinner network=new Spinner(this);network.setId(View.generateViewId());networkLabel.setLabelFor(network.getId());
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,MetaBook.PLATFORMS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);network.setAdapter(adapter);
        if(old!=null)network.setSelection(Math.max(0,java.util.Arrays.asList(MetaBook.PLATFORMS).indexOf(old.platform())));
        form.addView(network);
        EditText date=field(form,"Date et heure de Paris (facultatif)",old==null?"":old.date().replace('T',' '),false);
        date.setHint("2026-12-09 18:00");
        ScrollView scrollForm=new ScrollView(this);scrollForm.addView(form);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle(old==null?"Ajouter une méta":"Modifier la méta").setView(scrollForm)
            .setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",null).create();
        dlg.setOnShowListener(x->dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=input.getText().toString().trim(), when=date.getText().toString().trim().replace(' ','T');
            if(value.isEmpty()||MetaBook.count(value)>f.limit()){
                input.setError("Saisis de 1 à "+f.limit()+" caractères.");return;
            }
            if(!MetaBook.dateValid(when)){date.setError("Format : AAAA-MM-JJ HH:MM");return;}
            String platform=String.valueOf(network.getSelectedItem());
            MetaBook d=draft();MetaBook.Folder target=d.find(f.id());if(target==null)return;
            MetaBook.Entry entry;
            if(old==null)entry=new MetaBook.Entry(MetaBook.uid(),platform,value,"","",when,"à préparer",new JSONObject());
            else{
                MetaBook.Entry latest=findEntry(target,old.id());if(latest==null)return;
                boolean same=value.equals(latest.text());
                String status=same?latest.status():"à préparer";
                if("programmé".equals(status)&&when.isEmpty())status="validé";
                entry=new MetaBook.Entry(latest.id(),platform,same?latest.title():value,same?latest.description():"",same?latest.tags():"",when,status,latest.shared());
                target.items().removeIf(i->i.id().equals(latest.id()));
                int originalIndex=0;
                for(MetaBook.Entry i:f.items()){if(i.id().equals(latest.id()))break;originalIndex++;}
                target.items().add(Math.min(originalIndex,target.items().size()),entry);
            }
            if(old==null)target.items().add(entry);
            if(commit(d)){dlg.dismiss();render(true);}
        }));
        dlg.show();
    }
    private void readImport(Uri uri){
        if(uri==null||sheetShowing)return;sheetShowing=true;
        state.setText("Lecture du fichier…");
        io.execute(()->{
            try(InputStream input=getContentResolver().openInputStream(uri)){
                if(input==null)throw new IllegalStateException();
                ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
                while((n=input.read(buffer))!=-1){if(out.size()+n>MetaBook.MAX_BYTES)throw new IllegalStateException();out.write(buffer,0,n);}
                MetaBook incoming=MetaBook.read(out.toString(StandardCharsets.UTF_8.name()));
                if(incoming.folders.isEmpty())throw new IllegalStateException();
                runOnUiThread(()->{
                    sheetShowing=false;if(isFinishing()||isDestroyed())return;
                    state.setText("Vérifie le contenu de l’import.");
                    int total=incoming.folders.stream().mapToInt(p->p.items().size()).sum();
                    new AlertDialog.Builder(this).setTitle("Importer "+incoming.folders.size()+" dossier(s) ?")
                        .setMessage(total+" méta(s) détectée(s). Les validations locales déjà présentes ne seront pas écrasées.")
                        .setNegativeButton("Annuler",(dlg,w)->state.setText("Import annulé."))
                        .setPositiveButton("Importer",(dlg,w)->{
                            try{MetaBook d=draft();d.merge(incoming);if(commit(d)){folderId=null;render(false);}}catch(Exception ex){state.setText("Import impossible. Aucun changement enregistré.");}
                        }).show();
                });
            }catch(Exception ex){runOnUiThread(()->{sheetShowing=false;state.setText("Fichier incompatible. Choisis un export JSON Méta de 2 Mo maximum.");});}
        });
    }
    private void writeExport(Uri uri){
        if(uri==null)return;
        final byte[] data;
        try{data=book.json().getBytes(StandardCharsets.UTF_8);}catch(Exception ex){state.setText("Impossible de préparer l’export.");return;}
        io.execute(()->{
            try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                if(out==null)throw new IllegalStateException();
                out.write(data);
            }catch(Exception ex){runOnUiThread(()->state.setText("Impossible d’écrire le fichier d’export."));return;}
            runOnUiThread(()->state.setText("Sauvegarde JSON exportée ✓"));
        });
    }
}
