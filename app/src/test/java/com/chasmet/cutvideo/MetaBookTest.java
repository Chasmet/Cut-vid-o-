package com.chasmet.cutvideo;

import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class MetaBookTest {
    private static MetaBook source() {
        MetaBook b=new MetaBook();
        var e=new MetaBook.Entry("dalton-1","YouTube","Le Far West pose le décor.","","#RapFR","2026-12-09T18:00","à préparer",new JSONObject());
        b.folders.add(new MetaBook.Folder("dalton","Les Dalton","",100,new ArrayList<>(List.of(e))));
        return b;
    }
    @Test public void copiedTextExcludesDateAndCountsUnicode() throws Exception {
        {
            var e=source().folders.get(0).items().get(0);
            assertEquals("Le Far West pose le décor. #RapFR",e.text());
            assertEquals(2,MetaBook.count("🟢a"));
            assertTrue(MetaBook.dateValid("2026-12-09T18:00"));
            assertFalse(MetaBook.dateValid("2026-02-29T18:00"));
        }
    }
    @Test public void serializingReopeningAndUncheckingPersist() throws Exception {
        MetaBook b=source();
        var items=b.folders.get(0).items();
        items.set(0,items.get(0).validation(true).shared("youtubeCHK",true,"2026-12-06T16:23:00.000Z"));
        MetaBook reloaded=MetaBook.read(b.json());
        var row=reloaded.folders.get(0).items().get(0);
        assertTrue(row.validated());
        assertTrue(row.shared().has("youtubeCHK"));
        assertFalse(row.shared().has("youtubeQG"));
        reloaded.folders.get(0).items().set(0,row.shared("youtubeCHK",false,"").validation(false));
        row=MetaBook.read(reloaded.json()).folders.get(0).items().get(0);
        assertFalse(row.validated());
        assertFalse(row.shared().has("youtubeCHK"));
    }
    @Test public void reimportDoesNotDuplicateOrOverwriteExistingChecks() throws Exception {
        MetaBook b=source();
        var items=b.folders.get(0).items();
        items.set(0,items.get(0).validation(true).shared("instagram",true,"2026-12-06T16:23:00.000Z"));
        b.merge(source());b.merge(source());
        assertEquals(1,b.folders.size());assertEquals(1,items.size());
        assertTrue(items.get(0).validated());assertTrue(items.get(0).shared().has("instagram"));
    }
    @Test public void differingDraftWithSameIdIsKeptSeparatelyOnce() throws Exception {
        MetaBook b=source(), incoming=source();
        incoming.folders.get(0).items().set(0,new MetaBook.Entry("dalton-1","YouTube","Autre texte","","","2026-12-09T18:00","à préparer",new JSONObject()));
        b.merge(incoming);b.merge(incoming);
        assertEquals(2,b.folders.get(0).items().size());
        assertNotEquals(b.folders.get(0).items().get(0).id(),b.folders.get(0).items().get(1).id());
        MetaBook.read(b.json());
    }
    @Test public void remoteMayOnlyAddUnvalidatedDrafts() throws Exception {
        MetaBook b=source();
        assertEquals(1,MetaBook.readRemote(b.json()).folders.size());
        var items=b.folders.get(0).items();
        items.set(0,items.get(0).validation(true));
        try { MetaBook.readRemote(b.json());fail("Validation distante interdite"); }catch(IllegalArgumentException expected){}
        items.set(0,items.get(0).validation(false).shared("youtubeCHK",true,"2026-12-06T16:23:00.000Z"));
        try { MetaBook.readRemote(b.json());fail("Coche distante interdite"); }catch(IllegalArgumentException expected){}
    }
    @Test(expected=org.json.JSONException.class) public void rejectsUnknownFormat() throws Exception {
        MetaBook.read("{\"version\":2,\"projects\":[]}");
    }
}
