// SPDX-License-Identifier: Apache-2.0
package com.android.settings.system;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

import javax.net.ssl.HttpsURLConnection;

/** Channel selection is local. The service sees only the device, edition and build type. */
final class CloyuriOtaClient {
    static final String DEFAULT_SERVER = "https://zhuwangwang.shop/rom/ota";
    static final long MAX_ZIP_BYTES = 16L << 30;
    private static final long STORAGE_RESERVE = 512L << 20;
    private static final int MAX_INDEX_BYTES = 128 * 1024;

    private final String mDevice;
    private final String mProduct;
    private final String mEdition;
    private final String mVariant;
    private final String mFingerprint;
    private final String mIncremental;
    private final long mTimestamp;

    CloyuriOtaClient(String device, String product, String edition, String variant,
            String fingerprint, String incremental, long timestamp) {
        mDevice = device;
        mProduct = product;
        mEdition = edition.toLowerCase(Locale.ROOT);
        mVariant = variant;
        mFingerprint = fingerprint;
        mIncremental = incremental;
        mTimestamp = timestamp;
    }

    static final class Update {
        final String version;
        final String notes;
        final long size;
        final long timestamp;
        final String from;
        final String fingerprint;
        final String sha256;
        final URL url;

        Update(JSONObject row) throws JSONException, IOException {
            version = string(row, "version", 64);
            notes = row.has("notes") ? string(row, "notes", 2048) : "";
            size = number(row, "size");
            timestamp = number(row, "timestamp");
            from = string(row, "from", 512);
            fingerprint = string(row, "fingerprint", 512);
            sha256 = string(row, "sha256", 64);
            url = https(string(row, "url", 4096), false).toURL();
            if (size < 1 || size > MAX_ZIP_BYTES || timestamp <= 0
                    || !version.matches("[A-Za-z0-9._-]+") || !sha256.matches("[a-f0-9]{64}")) {
                throw new IOException("Invalid update properties");
            }
        }
    }

    private static String string(JSONObject obj, String key, int limit)
            throws JSONException, IOException {
        Object value = obj.get(key);
        if (!(value instanceof String) || ((String) value).length() > limit) {
            throw new IOException("Invalid string in update index");
        }
        return (String) value;
    }

    private static long number(JSONObject obj, String key) throws JSONException, IOException {
        Object value = obj.get(key);
        if (value instanceof Integer || value instanceof Long) return ((Number) value).longValue();
        throw new IOException("Invalid number in update index");
    }

    private static URI https(String value, boolean base) throws IOException {
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535
                    || (base && (uri.getRawQuery() != null || !uri.equals(uri.normalize())))) {
                throw new IOException("Expected an HTTPS URL");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IOException("Invalid HTTPS URL");
        }
    }

    static String normalizeServer(String input) throws IOException {
        String server = input.trim();
        if (server.length() > 512) throw new IOException("Server URL too long");
        return https(server, true).toASCIIString().replaceFirst("/+$", "");
    }

    String indexUrl(String base) throws IOException {
        if (!mDevice.matches("[A-Za-z0-9_-]+") || !mEdition.matches("gapps|vanilla")
                || !mVariant.matches("user|userdebug")) {
            throw new IOException("Unsupported update channel");
        }
        return normalizeServer(base) + "/v1/" + mDevice + "/" + mEdition + "/" + mVariant + ".json";
    }

    /** A signed fingerprint has the form brand/product/device:release/id/version:type/tags. */
    private boolean matchesBuild(String fingerprint, String version) {
        if (fingerprint == null || version == null || fingerprint.length() > 512
                || !version.matches("[A-Za-z0-9._-]{1,64}")) return false;
        String[] parts = fingerprint.split("/", -1);
        return parts.length == 6 && !parts[0].isEmpty() && parts[1].equals(mProduct)
                && parts[2].startsWith(mDevice + ":") && parts[2].length() > mDevice.length() + 1
                && !parts[3].isEmpty() && parts[4].equals(version + ":" + mVariant)
                && parts[5].equals("release-keys");
    }

    private boolean newerBuild(String target, String version, long timestamp) {
        return timestamp > mTimestamp && !mFingerprint.equals(target)
                && !mIncremental.equals(version) && matchesBuild(target, version);
    }

    private boolean matchesTarget(Update update) {
        return newerBuild(update.fingerprint, update.version, update.timestamp)
                && (update.from.equals("*") || update.from.equals(mFingerprint));
    }

    Update select(String json) throws IOException {
        if (json.length() > MAX_INDEX_BYTES) throw new IOException("Oversized update index");
        try {
            JSONObject index = new JSONObject(json);
            if (number(index, "schema") != 1 || !mDevice.equals(index.getString("device"))
                    || !mEdition.equals(index.getString("edition"))
                    || !mVariant.equals(index.getString("variant"))) {
                throw new IOException("Wrong update channel");
            }
            JSONArray rows = index.getJSONArray("updates");
            if (rows.length() > 64) throw new IOException("Too many update entries");
            Update best = null;
            for (int i = 0; i < rows.length(); ++i) {
                Update next = new Update(rows.getJSONObject(i));
                if (!matchesTarget(next)) continue;
                if (best == null || next.timestamp > best.timestamp
                        || (next.timestamp == best.timestamp && next.size < best.size)) {
                    best = next;
                }
            }
            return best;
        } catch (JSONException e) {
            throw new IOException("Malformed update index");
        }
    }

    /** Check signed metadata for both local and downloaded packages, after ZIP verification. */
    void checkMetadata(Update update, Map<String, String> metadata) throws IOException {
        String target = metadata.get("post-build");
        String version = metadata.get("post-build-incremental");
        long timestamp;
        try {
            timestamp = Long.parseLong(metadata.get("post-timestamp"));
        } catch (NumberFormatException e) {
            throw new IOException("Missing or invalid update time");
        }
        boolean incremental = metadata.containsKey("pre-build")
                || metadata.containsKey("pre-build-incremental");
        if (!"AB".equals(metadata.get("ota-type"))
                || !mDevice.equals(metadata.get("pre-device"))
                || metadata.containsKey("ota-wipe") || metadata.containsKey("ota-downgrade")
                || metadata.containsKey("spl-downgrade")
                || !newerBuild(target, version, timestamp)) {
            throw new IOException("Signed package is not a newer update for this product");
        }
        if (incremental && (!mFingerprint.equals(metadata.get("pre-build"))
                || !mIncremental.equals(metadata.get("pre-build-incremental")))) {
            throw new BaseMismatchException();
        }
        if (update != null && (!matchesTarget(update) || !update.fingerprint.equals(target)
                || !update.version.equals(version) || update.timestamp != timestamp
                || incremental == update.from.equals("*"))) {
            throw new IOException("Signed package does not match the selected update");
        }
    }

    static final class BaseMismatchException extends IOException {}

    private static HttpsURLConnection open(URL url) throws IOException {
        for (int hop = 0; hop <= 4; ++hop) {
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(25000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("User-Agent", "CloyuriUpdater/1");
            boolean keep = false;
            try {
                int code = connection.getResponseCode();
                if (code == 200) {
                    keep = true;
                    return connection;
                }
                String location = connection.getHeaderField("Location");
                if (location == null || (code != 301 && code != 302 && code != 303
                        && code != 307 && code != 308)) {
                    throw new IOException("Unexpected HTTP status " + code);
                }
                url = https(new URL(url, location).toExternalForm(), false).toURL();
            } finally {
                if (!keep) connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    Update check(String server) throws IOException {
        HttpsURLConnection connection = open(new URL(indexUrl(server)));
        try {
            if (connection.getContentLengthLong() > MAX_INDEX_BYTES) {
                throw new IOException("Oversized update index");
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] block = new byte[8192];
                int length;
                while ((length = in.read(block)) != -1) {
                    if (data.size() + length > MAX_INDEX_BYTES) {
                        throw new IOException("Oversized update index");
                    }
                    data.write(block, 0, length);
                }
            }
            return select(new String(data.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }

    static void download(Update update, File file, BooleanSupplier cancelled, IntConsumer progress)
            throws IOException {
        if (file.getParentFile().getUsableSpace() < update.size + STORAGE_RESERVE) {
            throw new InsufficientSpaceException();
        }
        HttpsURLConnection connection = open(update.url);
        try {
            long size = connection.getContentLengthLong();
            if (size >= 0 && size != update.size) throw new IOException("Unexpected file size");
            try (InputStream in = connection.getInputStream()) {
                copyVerified(update, in, file, cancelled, progress);
            }
        } finally {
            connection.disconnect();
        }
    }

    static final class InsufficientSpaceException extends IOException {}

    static void copyVerified(Update update, InputStream in, File file,
            BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
        long total = 0;
        int last = -1;
        try (FileOutputStream output = new FileOutputStream(file);
                BufferedOutputStream out = new BufferedOutputStream(output)) {
            byte[] buffer = new byte[256 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (cancelled.getAsBoolean()) throw new InterruptedIOException("Cancelled");
                total += count;
                if (total > update.size) throw new IOException("File exceeds declared size");
                digest.update(buffer, 0, count);
                out.write(buffer, 0, count);
                int percent = (int) (total * 100 / update.size);
                if (percent != last) {
                    last = percent;
                    progress.accept(percent);
                }
            }
            out.flush();
            output.getFD().sync();
        }
        StringBuilder actual = new StringBuilder(64);
        for (byte b : digest.digest()) {
            actual.append(Character.forDigit((b & 0xff) >>> 4, 16));
            actual.append(Character.forDigit(b & 15, 16));
        }
        if (total != update.size || !update.sha256.contentEquals(actual)) {
            throw new IOException("Package size or SHA-256 mismatch");
        }
    }
}
