package de.wortmonster.jbdtrigger;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;
import java.util.stream.Stream;

public final class TripFileMigrationTest {
    private static void check(boolean value,String message) {
        if(!value)throw new AssertionError(message);
    }
    private static File put(File root,String path,String text)throws Exception {
        File file=new File(root,path);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),text.getBytes(StandardCharsets.UTF_8));
        return file;
    }
    private static String read(File root,String path)throws Exception {
        return new String(Files.readAllBytes(new File(root,path).toPath()),StandardCharsets.UTF_8);
    }
    public static void main(String[] args)throws Exception {
        Path temp=Files.createTempDirectory("scootpit-migration-test");
        try {
            File source=temp.resolve("old").toFile(),target=temp.resolve("private").toFile();
            put(source,"profile-a/ride.csv","csv");
            put(source,"profile-a/ride.gpx","gpx");
            put(source,"profile-a/ride.json","metadata");
            put(source,"legacy/old.csv","orphan file");
            put(target,"profile-a/fallback.csv","already private");
            put(target,"profile-a/ride.csv","csv"); // interrupted copy can be resumed
            TripFileMigration.Result first=TripFileMigration.migrate(source,target);
            check(first.remaining==0,"Migration should complete");
            check(first.copied==3,"Only missing files copied");
            check(read(target,"profile-a/ride.gpx").equals("gpx"),"GPX retained");
            check(read(target,"profile-a/ride.json").equals("metadata"),"Metadata retained");
            check(read(target,"legacy/old.csv").equals("orphan file"),"Removed profile retained");
            check(read(target,"profile-a/fallback.csv").equals("already private"),"Fallback retained");
            check(!new File(source,"profile-a/ride.csv").exists(),"Verified old duplicate removed");
            check(TripFileMigration.migrate(source,target).copied==0,"Idempotent");

            put(source,"profile-a/conflict.csv","original");
            put(source,"profile-a/conflict.gpx","original companion");
            put(source,"profile-a/conflict.json","old metadata");
            put(target,"profile-a/conflict.csv","different existing recording");
            TripFileMigration.Result conflict=TripFileMigration.migrate(source,target);
            check(conflict.remaining==1,"Conflict reported");
            check(read(source,"profile-a/conflict.csv").equals("original"),"Original untouched");
            check(read(source,"profile-a/conflict.gpx").equals("original companion"),"Group retained");
            check(read(target,"profile-a/conflict.csv").equals("different existing recording"),"Existing recording untouched");
            check(!new File(target,"profile-a/conflict.json").exists(),"No split conflict group");

            put(source,"profile-b/protected.csv","unmoved");
            put(target,"profile-b","not a directory");
            TripFileMigration.Result failed=TripFileMigration.migrate(source,target);
            check(failed.remaining==2,"Unavailable destination reported");
            check(read(source,"profile-b/protected.csv").equals("unmoved"),"Write failure preserves old file");
        } finally {
            try(Stream<Path> paths=Files.walk(temp)){
                paths.sorted(Comparator.reverseOrder()).forEach(path->{try{Files.delete(path);}catch(Exception e){throw new RuntimeException(e);}});
            }
        }
        System.out.println("TripFileMigration tests passed");
    }
}
