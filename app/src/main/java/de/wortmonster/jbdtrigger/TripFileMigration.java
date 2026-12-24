package de.wortmonster.jbdtrigger;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Moves legacy app-specific external recordings into private storage without overwriting data. */
final class TripFileMigration {
    static final class Result {
        int copied, remaining;
    }

    private TripFileMigration() {}

    static Result migrate(File source, File destination) {
        Result result = new Result();
        if (source == null || !source.exists()) return result;
        if (!source.isDirectory() || Files.isSymbolicLink(source.toPath())) {
            result.remaining++;
            return result;
        }
        File[] profiles = source.listFiles();
        if (profiles == null) { result.remaining++; return result; }
        for (File profile : profiles) {
            if (!profile.isDirectory() || Files.isSymbolicLink(profile.toPath())
                    || !profile.getName().matches("[A-Za-z0-9-]{1,64}")) {
                result.remaining++;
                continue;
            }
            File[] files = profile.listFiles();
            if (files == null) { result.remaining++; continue; }
            Map<String,List<File>> groups = new TreeMap<>();
            for (File file : files) {
                if (!file.isFile() || Files.isSymbolicLink(file.toPath())) {
                    result.remaining++;
                    continue;
                }
                String name=file.getName();
                if (name.endsWith(".tmp")) name=name.substring(0,name.length()-4);
                int dot=name.lastIndexOf('.');
                String stem=dot>0?name.substring(0,dot):name;
                groups.computeIfAbsent(stem, ignored -> new ArrayList<>()).add(file);
            }
            File targetProfile = new File(destination, profile.getName());
            for (List<File> group : groups.values()) {
                try {
                    if (!targetProfile.isDirectory() && !targetProfile.mkdirs())
                        throw new IOException("Private storage unavailable");
                    if (Files.isSymbolicLink(targetProfile.toPath()))
                        throw new IOException("Invalid private directory");
                    // Preflight the complete ride. A conflict must not split its CSV/GPX/JSON set.
                    for (File file : group) {
                        File target = new File(targetProfile, file.getName());
                        if (target.exists() && !sameContents(file,target))
                            throw new IOException("Existing recording differs");
                    }
                    for (File file : group) {
                        File target = new File(targetProfile,file.getName());
                        if (!target.exists()) { copyVerified(file,target); result.copied++; }
                    }
                    // Only remove old duplicates once every file in this ride has been verified.
                    for (File file : group) {
                        if (!sameContents(file,new File(targetProfile,file.getName())))
                            throw new IOException("Verification failed");
                    }
                    for (File file : group) {
                        if (!sameContents(file,new File(targetProfile,file.getName())) || !file.delete())
                            throw new IOException("Legacy copy remains");
                    }
                } catch (IOException | SecurityException error) {
                    result.remaining++;
                }
            }
        }
        return result;
    }

    static boolean sameContents(File a, File b) throws IOException {
        if (!a.isFile() || !b.isFile() || Files.isSymbolicLink(a.toPath())
                || Files.isSymbolicLink(b.toPath()) || a.length()!=b.length()) return false;
        return MessageDigest.isEqual(digest(a),digest(b));
    }

    private static byte[] digest(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read=input.read(buffer))!=-1) digest.update(buffer,0,read);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException impossible) { throw new IOException(impossible); }
    }

    private static void copyVerified(File source, File target) throws IOException {
        File temp = File.createTempFile(".migration-", ".tmp", target.getParentFile());
        try {
            try (InputStream in = new BufferedInputStream(new FileInputStream(source));
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read=in.read(buffer))!=-1) out.write(buffer,0,read);
                out.getFD().sync();
            }
            if (!sameContents(source,temp)) throw new IOException("Copy verification failed");
            // Same-directory move, never REPLACE_EXISTING.
            Files.move(temp.toPath(),target.toPath());
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
