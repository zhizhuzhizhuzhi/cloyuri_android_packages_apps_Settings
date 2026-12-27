/*
 * Copyright (C) 2026 CloyuriOS
 */

package com.android.settings.system;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Parses an A/B OTA .zip package for UpdateEngine.applyPayload():
 * extracts metadata, payload_properties.txt, and exact uncompressed byte offset of payload.bin.
 */
final class CloyuriOtaPackageParser {
    private static final String ENTRY_PAYLOAD = "payload.bin";
    private static final String ENTRY_PROPERTIES = "payload_properties.txt";
    private static final String ENTRY_METADATA = "META-INF/com/android/metadata";

    private static final int SIG_EOCD = 0x06054b50;
    private static final int SIG_ZIP64_LOCATOR = 0x07064b50;
    private static final int SIG_ZIP64_EOCD = 0x06064b50;
    private static final int SIG_CENTRAL_DIR = 0x02014b50;
    private static final int SIG_LOCAL_HEADER = 0x04034b50;

    static final class ParsedPackage {
        @NonNull final File file;
        final long payloadOffset;
        final long payloadSize;
        @NonNull final String[] headers;
        @NonNull final Map<String, String> metadata;

        ParsedPackage(
                @NonNull File file,
                long payloadOffset,
                long payloadSize,
                @NonNull String[] headers,
                @NonNull Map<String, String> metadata) {
            this.file = file;
            this.payloadOffset = payloadOffset;
            this.payloadSize = payloadSize;
            this.headers = headers;
            this.metadata = metadata;
        }

        boolean isIncremental() {
            return !TextUtils.isEmpty(metadata.get("pre-build-incremental"))
                    || !TextUtils.isEmpty(metadata.get("pre-build"));
        }

        @NonNull
        String getTargetVersion() {
            final String v = metadata.get("post-build-incremental");
            return !TextUtils.isEmpty(v) ? v : "unknown";
        }

        @NonNull
        String getSecurityPatch() {
            final String v = metadata.get("post-security-patch-level");
            return !TextUtils.isEmpty(v) ? v : "unknown";
        }

        @NonNull
        String getPreDevice() {
            final String v = metadata.get("pre-device");
            return !TextUtils.isEmpty(v) ? v : "";
        }

        @Nullable
        String getPreBuildIncremental() {
            return metadata.get("pre-build-incremental");
        }
    }

    private CloyuriOtaPackageParser() {}

    @NonNull
    static ParsedPackage parse(@NonNull File zipFile) throws IOException {
        final Map<String, String> metadata = new HashMap<>();
        final List<String> headers = new ArrayList<>();
        final long payloadSize;

        try (ZipFile zf = new ZipFile(zipFile)) {
            final var entries = zf.entries();
            final var names = new java.util.HashSet<String>();
            while (entries.hasMoreElements()) {
                final ZipEntry entry = entries.nextElement();
                final String name = entry.getName();
                if (!names.add(name) || names.size() > 4096) {
                    throw new IOException("Ambiguous OTA archive");
                }
                if ((ENTRY_METADATA.equals(name) || ENTRY_PROPERTIES.equals(name))
                        && (entry.getSize() < 1 || entry.getSize() > 128 * 1024)) {
                    throw new IOException("Invalid metadata size");
                }
            }
            final ZipEntry payloadEntry = zf.getEntry(ENTRY_PAYLOAD);
            if (payloadEntry == null) {
                throw new IOException("Missing " + ENTRY_PAYLOAD);
            }
            if (payloadEntry.getMethod() != ZipEntry.STORED) {
                throw new IOException(ENTRY_PAYLOAD + " is not STORED (uncompressed)");
            }
            payloadSize = payloadEntry.getSize();
            if (payloadSize < 24 || payloadSize > zipFile.length()) {
                throw new IOException("Invalid " + ENTRY_PAYLOAD + " size: " + payloadSize);
            }

            final ZipEntry propEntry = zf.getEntry(ENTRY_PROPERTIES);
            final Map<String, String> properties = new HashMap<>();
            if (propEntry == null) {
                throw new IOException("Missing " + ENTRY_PROPERTIES);
            }
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(zf.getInputStream(propEntry), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    final String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        int eq = trimmed.indexOf('=');
                        if (eq <= 0 || headers.size() >= 64 || trimmed.length() > 8192
                                || properties.put(trimmed.substring(0, eq),
                                        trimmed.substring(eq + 1)) != null) {
                            throw new IOException("Invalid payload properties");
                        }
                        headers.add(trimmed);
                    }
                }
            }
            if (!Long.toString(payloadSize).equals(properties.get("FILE_SIZE"))
                    || !"0".equals(properties.getOrDefault("POWERWASH", "0"))
                    || !properties.containsKey("FILE_HASH")
                    || !properties.containsKey("METADATA_HASH")
                    || !properties.containsKey("METADATA_SIZE")) {
                throw new IOException("Incomplete or inconsistent payload properties");
            }

            final ZipEntry metaEntry = zf.getEntry(ENTRY_METADATA);
            if (metaEntry != null) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(zf.getInputStream(metaEntry), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        final int eq = line.indexOf('=');
                        if (eq > 0) {
                            if (metadata.put(line.substring(0, eq).trim(),
                                    line.substring(eq + 1).trim()) != null) {
                                throw new IOException("Duplicate OTA metadata key");
                            }
                        }
                    }
                }
            }
        }

        final long payloadOffset = findEntryDataOffset(zipFile, ENTRY_PAYLOAD);
        if (payloadOffset < 0 || payloadOffset > zipFile.length() - payloadSize) {
            throw new IOException("Invalid payload range");
        }
        try (RandomAccessFile in = new RandomAccessFile(zipFile, "r")) {
            in.seek(payloadOffset);
            if (in.readInt() != 0x43724155) { // CrAU
                throw new IOException("Invalid A/B payload header");
            }
        }
        return new ParsedPackage(
                zipFile,
                payloadOffset,
                payloadSize,
                headers.toArray(new String[0]),
                metadata);
    }

    static long findEntryDataOffset(@NonNull File zipFile, @NonNull String targetName)
            throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(zipFile, "r")) {
            final long fileLen = raf.length();
            if (fileLen < 22) {
                throw new IOException("File too small to be a ZIP archive");
            }
            final int maxSearch = (int) Math.min(fileLen, 65557L);
            final byte[] tail = new byte[maxSearch];
            final long tailStart = fileLen - maxSearch;
            raf.seek(tailStart);
            raf.readFully(tail);

            int eocdRel = -1;
            for (int i = maxSearch - 22; i >= 0; i--) {
                if (getIntLE(tail, i) == SIG_EOCD) {
                    final int commentLen = getUShortLE(tail, i + 20);
                    if (i + 22 + commentLen == maxSearch) {
                        eocdRel = i;
                        break;
                    }
                }
            }
            if (eocdRel < 0) {
                throw new IOException("ZIP End of Central Directory not found");
            }

            final long eocdAbs = tailStart + eocdRel;
            long cdOffset = getUIntLE(tail, eocdRel + 16);
            long cdEntries = getUShortLE(tail, eocdRel + 10);

            if (cdOffset == 0xFFFFFFFFL || cdEntries == 0xFFFFL) {
                // Parse ZIP64 EOCD Locator (20 bytes immediately before EOCD)
                if (eocdAbs < 20) {
                    throw new IOException("Invalid ZIP64 locator position");
                }
                final byte[] loc = new byte[20];
                raf.seek(eocdAbs - 20);
                raf.readFully(loc);
                if (getIntLE(loc, 0) != SIG_ZIP64_LOCATOR) {
                    throw new IOException("Missing ZIP64 EOCD locator");
                }
                final long zip64EocdOffset = getLongLE(loc, 8);
                final byte[] z64 = new byte[56];
                raf.seek(zip64EocdOffset);
                raf.readFully(z64);
                if (getIntLE(z64, 0) != SIG_ZIP64_EOCD) {
                    throw new IOException("Invalid ZIP64 EOCD signature");
                }
                cdEntries = getLongLE(z64, 32);
                cdOffset = getLongLE(z64, 48);
            }

            raf.seek(cdOffset);
            final byte[] cdHeader = new byte[46];
            for (long idx = 0; idx < cdEntries; idx++) {
                raf.readFully(cdHeader);
                if (getIntLE(cdHeader, 0) != SIG_CENTRAL_DIR) {
                    throw new IOException("Corrupt Central Directory entry at index " + idx);
                }
                final int nameLen = getUShortLE(cdHeader, 28);
                final int extraLen = getUShortLE(cdHeader, 30);
                final int commentLen = getUShortLE(cdHeader, 32);
                long localHeaderOffset = getUIntLE(cdHeader, 42);

                final byte[] nameBytes = new byte[nameLen];
                raf.readFully(nameBytes);
                final String name = new String(nameBytes, StandardCharsets.UTF_8);

                byte[] extraBytes = null;
                if (extraLen > 0) {
                    extraBytes = new byte[extraLen];
                    raf.readFully(extraBytes);
                }
                if (commentLen > 0) {
                    raf.skipBytes(commentLen);
                }

                if (targetName.equals(name)) {
                    if (localHeaderOffset == 0xFFFFFFFFL && extraBytes != null) {
                        localHeaderOffset = parseZip64LocalOffset(
                                extraBytes,
                                getUIntLE(cdHeader, 24) == 0xFFFFFFFFL,
                                getUIntLE(cdHeader, 20) == 0xFFFFFFFFL);
                    }
                    final byte[] lfh = new byte[30];
                    raf.seek(localHeaderOffset);
                    raf.readFully(lfh);
                    if (getIntLE(lfh, 0) != SIG_LOCAL_HEADER) {
                        throw new IOException("Invalid local file header for " + targetName);
                    }
                    final int lfhNameLen = getUShortLE(lfh, 26);
                    final int lfhExtraLen = getUShortLE(lfh, 28);
                    if (lfhNameLen != nameLen || getUShortLE(lfh, 8) != ZipEntry.STORED) {
                        throw new IOException("Inconsistent payload local header");
                    }
                    byte[] localName = new byte[lfhNameLen];
                    raf.readFully(localName);
                    if (!java.util.Arrays.equals(nameBytes, localName)) {
                        throw new IOException("Payload entry names differ");
                    }
                    return localHeaderOffset + 30L + lfhNameLen + lfhExtraLen;
                }
            }
            throw new IOException("Entry not found in Central Directory: " + targetName);
        }
    }

    private static long parseZip64LocalOffset(
            byte[] extra, boolean hasUncompSize, boolean hasCompSize) throws IOException {
        int pos = 0;
        while (pos + 4 <= extra.length) {
            final int tag = getUShortLE(extra, pos);
            final int size = getUShortLE(extra, pos + 2);
            pos += 4;
            if (tag == 0x0001 && pos + size <= extra.length) {
                int off = pos;
                if (hasUncompSize) off += 8;
                if (hasCompSize) off += 8;
                if (off + 8 <= pos + size) {
                    return getLongLE(extra, off);
                }
            }
            pos += size;
        }
        throw new IOException("ZIP64 local header offset not found");
    }

    @NonNull
    static String computeSha256(@NonNull File file) throws IOException {
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            final byte[] buf = new byte[65536];
            try (FileInputStream fis = new FileInputStream(file)) {
                int n;
                while ((n = fis.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            }
            final byte[] digest = md.digest();
            final StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private static int getUShortLE(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int getIntLE(byte[] b, int off) {
        return ByteBuffer.wrap(b, off, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static long getUIntLE(byte[] b, int off) {
        return getIntLE(b, off) & 0xFFFFFFFFL;
    }

    private static long getLongLE(byte[] b, int off) {
        return ByteBuffer.wrap(b, off, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
    }
}
