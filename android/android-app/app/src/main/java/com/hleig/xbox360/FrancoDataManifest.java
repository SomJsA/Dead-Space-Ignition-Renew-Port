package com.hleig.xbox360;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Verifies an import before the staging directory is used as game data. */
final class FrancoDataManifest {
    static final String CATALOG = "franco-catalog.tsv";
    static final long MAX_BYTES = 256 * 1024;
    private static final Pattern ROW = Pattern.compile("([0-9a-fA-F]{64}) \\*([^\\r\\n]+)");

    private FrancoDataManifest() {}

    static void verify(BufferedReader manifest, Map<String, String> checksums,
                       BufferedReader catalog) throws IOException {
        Set<String> unlisted = new HashSet<>(checksums.keySet());
        for (String row; (row = manifest.readLine()) != null;) {
            Matcher parsed = ROW.matcher(row);
            if (!parsed.matches()) throw new IOException("Invalid Franco game data manifest row.");
            String path = parsed.group(2);
            if (!unlisted.remove(path) || !parsed.group(1).equalsIgnoreCase(checksums.get(path))) {
                throw new IOException("Franco game data failed verification: " + path);
            }
        }
        if (!unlisted.isEmpty()) throw new IOException("Files are missing from the Franco manifest.");
        if (catalog == null) return; // The shipped original manifest was already checked as a whole.

        Set<String> unexpected = new HashSet<>(checksums.keySet());
        for (String row; (row = catalog.readLine()) != null;) {
            String[] fields = row.split("\t", 2);
            if (fields.length != 2) throw new IOException("Invalid bundled Franco catalog.");
            String requirement = fields[0];
            String path = fields[1];
            String actual = checksums.get(path);
            if (!"optional".equals(requirement) && (actual == null
                    || (!"video".equals(requirement) && !requirement.equals(actual)))) {
                throw new IOException("Missing or mismatched Franco game data: " + path);
            }
            unexpected.remove(path);
        }
        if (!unexpected.isEmpty()) throw new IOException("Unexpected files in Franco game data.");
    }
}
