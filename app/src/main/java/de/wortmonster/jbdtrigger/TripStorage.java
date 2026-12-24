package de.wortmonster.jbdtrigger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class TripStorage {
    static final String MIGRATION_ERROR="trip_migration_error";
    private static final String ROOT="ScootPit-BMS";
    private static final String LEGACY_ROOT="trip_migration_legacy_root";
    private TripStorage() {}

    static File privateRoot(Context context) {
        return new File(new File(context.getFilesDir(),"trips"),ROOT);
    }
    static File legacyRoot(Context context) {
        File external=context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        return external==null?null:new File(external,ROOT);
    }
    static File folder(Context context,String profile) {
        return new File(privateRoot(context),profile);
    }
    static List<File> folders(Context context,String profile) {
        List<File> result=new ArrayList<>();
        result.add(folder(context,profile));
        File old=legacyRoot(context);
        if(old!=null) {
            File legacy=new File(old,profile);
            if(legacy.isDirectory())result.add(legacy);
        }
        return result;
    }

    /** Resolves saved paths after a verified migration; a conflicting legacy file stays accessible. */
    static File resolve(Context context,String path) {
        File original=new File(path);
        if(original.isFile())return original;
        File old=legacyRoot(context);
        if(old==null){
            String known=context.getSharedPreferences("settings",Context.MODE_PRIVATE).getString(LEGACY_ROOT,"");
            if(!known.isEmpty())old=new File(known);
        }
        if(old!=null)try {
            String prefix=old.getCanonicalPath()+File.separator;
            String canonical=original.getCanonicalPath();
            if(canonical.startsWith(prefix)) {
                File migrated=new File(privateRoot(context),canonical.substring(prefix.length()));
                if(migrated.isFile())return migrated;
            }
        }catch(IOException ignored){}
        return original;
    }

    /** Called only by the local storage worker, not by the UI or Bluetooth callback. */
    static void migrate(Context context,SharedPreferences prefs) {
        try {
            File legacy=legacyRoot(context);
            if(legacy==null)return; // retry whenever the storage worker is started or requested
            // Persist the known root before deleting verified originals, so pending paths survive an unmounted volume.
            if(!prefs.edit().putString(LEGACY_ROOT,legacy.getAbsolutePath()).commit())return;
            TripFileMigration.Result result=TripFileMigration.migrate(legacy,privateRoot(context));
            SharedPreferences.Editor edit=prefs.edit();
            if(result.remaining>0)edit.putString(MIGRATION_ERROR,
                "Alte Fahrten konnten nicht vollständig in den geschützten App-Speicher übernommen werden. Originale bleiben erhalten; Speicherung erneut versuchen.");
            else edit.remove(MIGRATION_ERROR);
            for(String key:new String[]{"last_csv","last_gpx"}) {
                String old=prefs.getString(key,"");
                if(old.isEmpty())continue;
                File now=resolve(context,old);
                if(now.isFile()&&!old.equals(now.getAbsolutePath())
                        && old.equals(prefs.getString(key,"")))edit.putString(key,now.getAbsolutePath());
            }
            edit.apply();
        }catch(RuntimeException error) {
            prefs.edit().putString(MIGRATION_ERROR,"Geschützter Fahrten-Speicher nicht vollständig übernommen; Originale bleiben erhalten.").apply();
        }
    }
}
