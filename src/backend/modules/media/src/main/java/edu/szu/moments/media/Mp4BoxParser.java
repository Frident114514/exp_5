package edu.szu.moments.media;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 纯 Java ISO BMFF / MP4 盒结构解析器：提取视频时长、分辨率及 FastStart（moov 是否位于 mdat 之前）。
 */
public final class Mp4BoxParser {
    private static final int MAX_BOX_DEPTH = 6;
    private static final long MAX_MOOV_SCAN_BYTES = 16L * 1024 * 1024;

    private Mp4BoxParser() {}

    public record ParsedMp4(Double durationSeconds, Integer width, Integer height, boolean fastStart) {
        public static ParsedMp4 empty(boolean fastStart) {
            return new ParsedMp4(null, null, null, fastStart);
        }
    }

    public static ParsedMp4 parse(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return ParsedMp4.empty(false);
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long fileSize = channel.size();
            long moovOffset = -1;
            long moovSize = 0;
            long mdatOffset = -1;

            long pos = 0;
            while (pos + 8 <= fileSize) {
                BoxHeader header = readBoxHeader(channel, pos, fileSize);
                if (header == null) {
                    break;
                }
                if ("moov".equals(header.type()) && moovOffset < 0) {
                    moovOffset = pos;
                    moovSize = header.payloadSize();
                } else if ("mdat".equals(header.type()) && mdatOffset < 0) {
                    mdatOffset = pos;
                }
                pos = header.nextBoxOffset();
            }

            boolean fastStart = moovOffset >= 0 && (mdatOffset < 0 || moovOffset < mdatOffset);
            if (moovOffset < 0 || moovSize <= 0 || moovSize > MAX_MOOV_SCAN_BYTES) {
                return ParsedMp4.empty(fastStart);
            }

            ByteBuffer moovPayload = ByteBuffer.allocate((int) moovSize).order(ByteOrder.BIG_ENDIAN);
            long payloadStart = readBoxHeader(channel, moovOffset, fileSize).payloadOffset();
            channel.position(payloadStart);
            while (moovPayload.hasRemaining()) {
                if (channel.read(moovPayload) < 0) {
                    break;
                }
            }
            moovPayload.flip();
            ScanResult result = new ScanResult();
            scanContainer(moovPayload, 0, moovPayload.limit(), 0, result);
            Double roundedDuration = result.durationSeconds == null
                ? null
                : Math.round(result.durationSeconds * 100.0) / 100.0;
            return new ParsedMp4(roundedDuration, result.width, result.height, fastStart);
        } catch (Exception ignored) {
            return ParsedMp4.empty(false);
        }
    }

    private record BoxHeader(String type, long payloadOffset, long payloadSize, long nextBoxOffset) {}

    private static final class ScanResult {
        Double durationSeconds;
        Integer width;
        Integer height;
    }

    private static BoxHeader readBoxHeader(FileChannel channel, long offset, long limit) throws IOException {
        if (offset + 8 > limit) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN);
        buf.limit(8);
        channel.position(offset);
        if (channel.read(buf) < 8) {
            return null;
        }
        buf.flip();
        long size = Integer.toUnsignedLong(buf.getInt());
        byte[] typeBytes = new byte[4];
        buf.get(typeBytes);
        String type = new String(typeBytes, StandardCharsets.US_ASCII);
        long headerLen = 8;
        if (size == 1) {
            if (offset + 16 > limit) {
                return null;
            }
            buf.clear();
            buf.limit(8);
            if (channel.read(buf) < 8) {
                return null;
            }
            buf.flip();
            size = buf.getLong();
            headerLen = 16;
        } else if (size == 0) {
            size = limit - offset;
        }
        if (size < headerLen || offset + size > limit) {
            return null;
        }
        return new BoxHeader(type, offset + headerLen, size - headerLen, offset + size);
    }

    private static void scanContainer(ByteBuffer buf, int start, int end, int depth, ScanResult out) {
        if (depth > MAX_BOX_DEPTH) {
            return;
        }
        int pos = start;
        while (pos + 8 <= end) {
            long size = Integer.toUnsignedLong(buf.getInt(pos));
            String type = new String(
                new byte[]{buf.get(pos + 4), buf.get(pos + 5), buf.get(pos + 6), buf.get(pos + 7)},
                StandardCharsets.US_ASCII
            );
            int headerLen = 8;
            if (size == 1 && pos + 16 <= end) {
                size = buf.getLong(pos + 8);
                headerLen = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerLen || pos + size > end) {
                break;
            }
            int childStart = pos + headerLen;
            int childEnd = (int) (pos + size);

            if ("mvhd".equals(type)) {
                parseMvhd(buf, childStart, childEnd, out);
            } else if ("tkhd".equals(type)) {
                parseTkhd(buf, childStart, childEnd, out);
            } else if ("trak".equals(type) || "mdia".equals(type) || "moov".equals(type)) {
                scanContainer(buf, childStart, childEnd, depth + 1, out);
            }
            pos = childEnd;
        }
    }

    private static void parseMvhd(ByteBuffer buf, int start, int end, ScanResult out) {
        if (start + 20 > end) {
            return;
        }
        int version = buf.get(start) & 0xFF;
        long timescale;
        long duration;
        if (version == 1) {
            if (start + 32 > end) {
                return;
            }
            timescale = Integer.toUnsignedLong(buf.getInt(start + 20));
            duration = buf.getLong(start + 24);
        } else {
            timescale = Integer.toUnsignedLong(buf.getInt(start + 12));
            duration = Integer.toUnsignedLong(buf.getInt(start + 16));
        }
        if (timescale > 0 && duration > 0) {
            out.durationSeconds = (double) duration / (double) timescale;
        }
    }

    private static void parseTkhd(ByteBuffer buf, int start, int end, ScanResult out) {
        if (start + 4 > end) {
            return;
        }
        int version = buf.get(start) & 0xFF;
        int widthOffset = version == 1 ? start + 88 : start + 76;
        if (widthOffset + 8 > end) {
            return;
        }
        // tkhd width and height are 16.16 fixed-point unsigned integers
        int width = buf.getInt(widthOffset) >>> 16;
        int height = buf.getInt(widthOffset + 4) >>> 16;
        if (width > 0 && height > 0) {
            out.width = width;
            out.height = height;
        }
    }
}
