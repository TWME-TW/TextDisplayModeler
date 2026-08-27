package dev.twme.textdisplaymodeler.loader;

import dev.twme.textdisplaymodeler.model.Facet;
import org.joml.Vector3f;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class STLReader {
    private static final int BINARY_HEADER_SIZE = 80;
    private static final int BINARY_COUNT_SIZE = Integer.BYTES;
    private static final int BINARY_FACET_SIZE = 50;

    /**
     * Reads an STL file (detects whether it is ASCII or Binary).
     *
     * @param file the STL file to read
     * @return a list of facets
     * @throws IOException if an I/O error occurs
     */
    public static List<Facet> read(File file) throws IOException {
        if (isBinary(file)) {
            try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(file))) {
                return readBinary(bis, file.length());
            }
        }

        return readAscii(new FileInputStream(file));
    }

    private static boolean isBinary(File file) throws IOException {
        if (file.length() < BINARY_HEADER_SIZE + BINARY_COUNT_SIZE) {
            return false;
        }

        byte[] headerAndCount = new byte[BINARY_HEADER_SIZE + BINARY_COUNT_SIZE];
        try (InputStream input = new FileInputStream(file)) {
            readFully(input, headerAndCount, "header and facet count");
        }

        long facetCount = Integer.toUnsignedLong(ByteBuffer.wrap(headerAndCount, BINARY_HEADER_SIZE,
                BINARY_COUNT_SIZE).order(ByteOrder.LITTLE_ENDIAN).getInt());
        long expectedSize = BINARY_HEADER_SIZE + BINARY_COUNT_SIZE + facetCount * BINARY_FACET_SIZE;

        // A binary STL header is arbitrary text and is allowed to start with "solid".
        // The declared facet count and exact file size provide an unambiguous signal.
        if (expectedSize == file.length()) {
            return true;
        }

        String prefix = new String(headerAndCount, StandardCharsets.US_ASCII).stripLeading();
        if (!prefix.regionMatches(true, 0, "solid", 0, "solid".length())) {
            return true;
        }

        // A malformed or truncated binary file may not match its declared size.
        // Binary headers/counts normally expose NUL or other control bytes, while an
        // ASCII STL's opening text does not.
        for (byte value : headerAndCount) {
            int unsignedValue = Byte.toUnsignedInt(value);
            if (unsignedValue == 0
                    || (unsignedValue < 0x20 && unsignedValue != '\t'
                    && unsignedValue != '\n' && unsignedValue != '\r')) {
                return true;
            }
        }
        return false;
    }

    private static List<Facet> readBinary(InputStream is, long fileSize) throws IOException {
        byte[] header = new byte[BINARY_HEADER_SIZE];
        readFully(is, header, "header");

        byte[] countBytes = new byte[BINARY_COUNT_SIZE];
        readFully(is, countBytes, "facet count");

        long unsignedFacetCount = Integer.toUnsignedLong(
                ByteBuffer.wrap(countBytes).order(ByteOrder.LITTLE_ENDIAN).getInt());
        long expectedSize = BINARY_HEADER_SIZE + BINARY_COUNT_SIZE
                + unsignedFacetCount * BINARY_FACET_SIZE;
        if (expectedSize > fileSize) {
            throw new IOException("Malformed binary STL: expected " + expectedSize
                    + " bytes for " + unsignedFacetCount + " facets, but file has " + fileSize);
        }
        if (unsignedFacetCount > Integer.MAX_VALUE) {
            throw new IOException("Malformed binary STL: facet count is too large: " + unsignedFacetCount);
        }

        int facetCount = (int) unsignedFacetCount;
        List<Facet> facets = new ArrayList<>(facetCount);

        byte[] facetBuffer = new byte[BINARY_FACET_SIZE];
        for (int i = 0; i < facetCount; i++) {
            readFully(is, facetBuffer, "facet " + (i + 1));
            ByteBuffer bb = ByteBuffer.wrap(facetBuffer).order(ByteOrder.LITTLE_ENDIAN);
            
            // Convert STL Z-up to Minecraft Y-up: STL(x,y,z) -> MC(y,z,x)
            // This cyclic permutation has det=+1 (preserves face winding)
            float nx = bb.getFloat(), ny = bb.getFloat(), nz = bb.getFloat();
            Vector3f normal = new Vector3f(ny, nz, nx);
            float v1x = bb.getFloat(), v1y = bb.getFloat(), v1z = bb.getFloat();
            Vector3f v1 = new Vector3f(v1y, v1z, v1x);
            float v2x = bb.getFloat(), v2y = bb.getFloat(), v2z = bb.getFloat();
            Vector3f v2 = new Vector3f(v2y, v2z, v2x);
            float v3x = bb.getFloat(), v3y = bb.getFloat(), v3z = bb.getFloat();
            Vector3f v3 = new Vector3f(v3y, v3z, v3x);
            // bb.getShort(); // attribute byte count

            facets.add(new Facet(v1, v2, v3, normal));
        }

        return facets;
    }

    private static void readFully(InputStream input, byte[] buffer, String field) throws IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int read = input.read(buffer, offset, buffer.length - offset);
            if (read == -1) {
                throw new IOException("Malformed binary STL: incomplete " + field);
            }
            offset += read;
        }
    }

    private static List<Facet> readAscii(InputStream is) throws IOException {
        List<Facet> facets = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
            String line;
            Vector3f normal = null;
            List<Vector3f> vertices = new ArrayList<>();

            while ((line = reader.readLine()) != null) {
                line = line.trim().toLowerCase();
                if (line.startsWith("facet normal")) {
                    String[] parts = line.split("\\s+");
                    // Convert STL Z-up to Minecraft Y-up: STL(x,y,z) -> MC(y,z,x)
                    normal = new Vector3f(
                            Float.parseFloat(parts[3]),
                            Float.parseFloat(parts[4]),
                            Float.parseFloat(parts[2])
                    );
                } else if (line.startsWith("vertex")) {
                    String[] parts = line.split("\\s+");
                    // Convert STL Z-up to Minecraft Y-up: STL(x,y,z) -> MC(y,z,x)
                    vertices.add(new Vector3f(
                            Float.parseFloat(parts[2]),
                            Float.parseFloat(parts[3]),
                            Float.parseFloat(parts[1])
                    ));
                } else if (line.startsWith("endfacet")) {
                    if (vertices.size() == 3) {
                        facets.add(new Facet(vertices.get(0), vertices.get(1), vertices.get(2), normal));
                    }
                    vertices.clear();
                }
            }
        }
        return facets;
    }
}
