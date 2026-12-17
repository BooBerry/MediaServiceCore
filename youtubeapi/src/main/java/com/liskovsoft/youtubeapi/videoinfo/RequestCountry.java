package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;

import okio.ByteString;

/**
 * The country YouTube placed a request in, from the visitor data its answer carries (responseContext.visitorData): a base64 protobuf
 * whose field 6 holds the country code as its field 1 ("CgtKUzhYdzZleXI1MCiRy5HZBjIKCgJVUxIEGgAgHg%3D%3D" is "US"). Not translated,
 * unlike a refusal's reason: what tells a video not played in that country (see VideoInfo#isRegionBlocked). fixgeo 2026-12-17: the
 * same in the answers of WEB, TVHTML5, IOS, ANDROID_VR and WEB_EMBEDDED_PLAYER.
 */
public final class RequestCountry {
    private static final int FIELD_REGION = 6;
    private static final int FIELD_COUNTRY = 1;
    private static final int WIRE_VARINT = 0;
    private static final int WIRE_FIXED64 = 1;
    private static final int WIRE_BYTES = 2;
    private static final int WIRE_FIXED32 = 5;

    private RequestCountry() {
    }

    /**
     * @param visitorData as the answer has it, its padding URL-encoded or not
     * @return the two-letter country code, null when there's none or it can't be read
     */
    @Nullable
    public static String of(@Nullable String visitorData) {
        if (visitorData == null || visitorData.isEmpty()) {
            return null;
        }

        ByteString decoded = ByteString.decodeBase64(visitorData.replace("%3D", "=").replace("%3d", "="));

        if (decoded == null) {
            return null;
        }

        byte[] region = findBytes(decoded.toByteArray(), FIELD_REGION);
        byte[] country = region != null ? findBytes(region, FIELD_COUNTRY) : null;

        if (country == null || country.length != 2 || !isUpperLetter(country[0]) || !isUpperLetter(country[1])) {
            return null;
        }

        return new String(new char[] {(char) country[0], (char) country[1]});
    }

    /**
     * The first length-delimited field of this number in a protobuf message, null for none or a message that can't be read
     */
    @Nullable
    private static byte[] findBytes(byte[] message, int fieldNumber) {
        int[] pos = {0};

        while (pos[0] < message.length) {
            long key = readVarint(message, pos);

            if (key < 0) {
                return null;
            }

            int wireType = (int) (key & 7);
            long number = key >>> 3;

            switch (wireType) {
                case WIRE_VARINT:
                    if (readVarint(message, pos) < 0) {
                        return null;
                    }
                    break;
                case WIRE_FIXED64:
                    pos[0] += 8;
                    break;
                case WIRE_FIXED32:
                    pos[0] += 4;
                    break;
                case WIRE_BYTES:
                    long length = readVarint(message, pos);

                    if (length < 0 || length > message.length - pos[0]) {
                        return null;
                    }

                    if (number == fieldNumber) {
                        byte[] bytes = new byte[(int) length];
                        System.arraycopy(message, pos[0], bytes, 0, (int) length);
                        return bytes;
                    }

                    pos[0] += (int) length;
                    break;
                default:
                    return null;
            }
        }

        return null;
    }

    /**
     * @return the varint at the position, which it moves past it; -1 for one cut short or too long
     */
    private static long readVarint(byte[] message, int[] pos) {
        long value = 0;

        for (int shift = 0; shift < 64; shift += 7) {
            if (pos[0] >= message.length) {
                return -1;
            }

            byte b = message[pos[0]++];
            value |= (long) (b & 0x7F) << shift;

            if ((b & 0x80) == 0) {
                return value;
            }
        }

        return -1;
    }

    private static boolean isUpperLetter(byte b) {
        return b >= 'A' && b <= 'Z';
    }
}
