package local.plaincraft.acnailong1;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;

final class McaRegionRelocator {
    private static final int SECTOR_BYTES = 4096;
    private static final int HEADER_BYTES = 8192;
    private static final int MAX_CHUNK_BYTES = 16 * 1024 * 1024;
    private static final int CHUNK_HEADER_BYTES = Integer.BYTES + 1;
    private static final int MAX_INLINE_PAYLOAD = 255 * SECTOR_BYTES - CHUNK_HEADER_BYTES;

    private McaRegionRelocator() {
    }

    static Result relocate(Path source, Path destination, int sourceRegionX, int sourceRegionZ,
                           int offsetChunksX, int offsetChunksZ, int dataVersion) throws IOException {
        if (offsetChunksX == 0 && offsetChunksZ == 0) {
            return copyUnchanged(source, destination);
        }
        Path temporary = temporaryPath(destination);
        Files.createDirectories(destination.getParent());
        Files.deleteIfExists(temporary);
        long sourceBytes = Files.size(source);
        long started = System.nanoTime();
        long readNanos = 0L;
        long decodeNanos = 0L;
        long patchNanos = 0L;
        long encodeNanos = 0L;
        long writeNanos = 0L;
        long rawBytes = 0L;
        int chunks = 0;
        byte[] outputLocations = new byte[SECTOR_BYTES];
        byte[] outputTimestamps = new byte[SECTOR_BYTES];
        int currentSector = 2;
        try (RandomAccessFile input = new RandomAccessFile(source.toFile(), "r");
             RandomAccessFile output = new RandomAccessFile(temporary.toFile(), "rw");
             ChunkCodec codec = new ChunkCodec()) {
            if (input.length() < HEADER_BYTES) {
                throw new IOException("Sanctuary of the Holy Name Region header is truncated: " + source);
            }
            byte[] locations = new byte[SECTOR_BYTES];
            input.readFully(locations);
            List<ChunkLocation> chunkLocations = readLocations(source, input.length(), locations);
            chunkLocations.sort(Comparator.comparingInt(ChunkLocation::sectorOffset));
            output.setLength(HEADER_BYTES);
            output.seek(HEADER_BYTES);
            byte[] header = new byte[CHUNK_HEADER_BYTES];
            int timestamp = (int) Instant.now().getEpochSecond();
            BinaryNbtRelocator relocator = new BinaryNbtRelocator();
            for (ChunkLocation location : chunkLocations) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Sanctuary of the Holy Name Region relocation interrupted");
                }
                long readStarted = System.nanoTime();
                input.seek((long) location.sectorOffset() * SECTOR_BYTES);
                input.readFully(header);
                int length = readInt(header, 0);
                if (length < 1 || length > location.sectorCount() * SECTOR_BYTES - Integer.BYTES) {
                    throw new IOException("Invalid Sanctuary of the Holy Name chunk length in " + source
                        + " slot " + location.slot());
                }
                int compression = header[4] & 0xff;
                if ((compression & 0x80) != 0) {
                    throw new IOException("External .mcc chunks are not supported by Sanctuary of the Holy Name snapshots");
                }
                int payloadLength = length - 1;
                byte[] inputBuffer = codec.input(payloadLength);
                input.readFully(inputBuffer, 0, payloadLength);
                readNanos += System.nanoTime() - readStarted;

                long decodeStarted = System.nanoTime();
                int rawLength = codec.decode(compression, payloadLength);
                decodeNanos += System.nanoTime() - decodeStarted;
                rawBytes += rawLength;

                int localX = location.slot() & 31;
                int localZ = location.slot() >>> 5;
                int expectedX = sourceRegionX * 32 + localX;
                int expectedZ = sourceRegionZ * 32 + localZ;
                long patchStarted = System.nanoTime();
                relocator.relocate(
                    codec.raw(), rawLength, expectedX, expectedZ, dataVersion,
                    offsetChunksX, offsetChunksZ
                );
                patchNanos += System.nanoTime() - patchStarted;

                long encodeStarted = System.nanoTime();
                int encodedLength = codec.encode(compression, rawLength);
                encodeNanos += System.nanoTime() - encodeStarted;
                int recordBytes = encodedLength + CHUNK_HEADER_BYTES;
                int sectors = (recordBytes + SECTOR_BYTES - 1) / SECTOR_BYTES;
                if (sectors > 255) {
                    throw new IOException("Sanctuary of the Holy Name snapshot chunk requires external .mcc storage");
                }
                writeInt(outputLocations, location.slot() * 4, (currentSector << 8) | sectors);
                writeInt(outputTimestamps, location.slot() * 4, timestamp);

                long writeStarted = System.nanoTime();
                // 解码后数据已在 raw 或 encoded 中，复用输入区拼成完整扇区，顺序写入一次。
                int paddedBytes = sectors * SECTOR_BYTES;
                byte[] record = codec.input(paddedBytes);
                writeInt(record, 0, encodedLength + 1);
                record[4] = (byte) compression;
                System.arraycopy(codec.encoded(compression), 0, record, CHUNK_HEADER_BYTES, encodedLength);
                Arrays.fill(record, recordBytes, paddedBytes, (byte) 0);
                output.write(record, 0, paddedBytes);
                writeNanos += System.nanoTime() - writeStarted;
                currentSector += sectors;
                chunks++;
            }
            long headerStarted = System.nanoTime();
            output.seek(0L);
            output.write(outputLocations);
            output.write(outputTimestamps);
            output.setLength((long) currentSector * SECTOR_BYTES);
            output.getChannel().force(false);
            writeNanos += System.nanoTime() - headerStarted;
        } catch (Exception exception) {
            Files.deleteIfExists(temporary);
            if (exception instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Unable to relocate Sanctuary of the Holy Name Region " + source, exception);
        }
        moveAtomically(temporary, destination);
        return new Result(
            destination, chunks, sourceBytes, Files.size(destination), rawBytes,
            System.nanoTime() - started, readNanos, decodeNanos, patchNanos,
            encodeNanos, writeNanos, false
        );
    }

    static Validation validate(Path region, int regionX, int regionZ, int dataVersion) throws IOException {
        int chunks = 0;
        long rawBytes = 0L;
        long started = System.nanoTime();
        try (RandomAccessFile input = new RandomAccessFile(region.toFile(), "r");
             ChunkCodec codec = new ChunkCodec()) {
            if (input.length() < HEADER_BYTES) {
                throw new IOException("Sanctuary of the Holy Name Region header is truncated: " + region);
            }
            byte[] locations = new byte[SECTOR_BYTES];
            input.readFully(locations);
            List<ChunkLocation> chunkLocations = readLocations(region, input.length(), locations);
            BinaryNbtRelocator relocator = new BinaryNbtRelocator();
            byte[] header = new byte[CHUNK_HEADER_BYTES];
            for (ChunkLocation location : chunkLocations) {
                input.seek((long) location.sectorOffset() * SECTOR_BYTES);
                input.readFully(header);
                int length = readInt(header, 0);
                if (length < 1 || length > location.sectorCount() * SECTOR_BYTES - Integer.BYTES) {
                    throw new IOException("Invalid relocated chunk length in " + region
                        + " slot " + location.slot());
                }
                int compression = header[4] & 0xff;
                if ((compression & 0x80) != 0) {
                    throw new IOException("External .mcc chunks are not supported by Sanctuary of the Holy Name snapshots");
                }
                int payloadLength = length - 1;
                byte[] inputBuffer = codec.input(payloadLength);
                input.readFully(inputBuffer, 0, payloadLength);
                int rawLength = codec.decode(compression, payloadLength);
                int expectedX = regionX * 32 + (location.slot() & 31);
                int expectedZ = regionZ * 32 + (location.slot() >>> 5);
                relocator.relocate(codec.raw(), rawLength, expectedX, expectedZ, dataVersion, 0, 0);
                rawBytes += rawLength;
                chunks++;
            }
        }
        return new Validation(chunks, rawBytes, System.nanoTime() - started);
    }

    static Path temporaryPath(Path destination) {
        return destination.resolveSibling(destination.getFileName() + ".tmp");
    }

    private static Result copyUnchanged(Path source, Path destination) throws IOException {
        Path temporary = temporaryPath(destination);
        Files.createDirectories(destination.getParent());
        Files.deleteIfExists(temporary);
        long started = System.nanoTime();
        int chunks;
        long bytes;
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
            // 长度与区块计数均来自将要发布的副本，换源不会混用两份区域文件的元数据。
            try (RandomAccessFile input = new RandomAccessFile(temporary.toFile(), "r")) {
                bytes = input.length();
                if (bytes < HEADER_BYTES) {
                    throw new IOException("Sanctuary of the Holy Name Region header is truncated: " + source);
                }
                byte[] locations = new byte[SECTOR_BYTES];
                input.readFully(locations);
                chunks = readLocations(temporary, bytes, locations).size();
            }
            moveAtomically(temporary, destination);
        } catch (IOException exception) {
            Files.deleteIfExists(temporary);
            throw exception;
        }
        return new Result(
            destination, chunks, bytes, bytes, 0L, System.nanoTime() - started,
            0L, 0L, 0L, 0L, 0L, true
        );
    }

    private static List<ChunkLocation> readLocations(Path source, long fileLength, byte[] locations)
            throws IOException {
        List<ChunkLocation> result = new ArrayList<>();
        for (int slot = 0; slot < 1024; slot++) {
            int location = readInt(locations, slot * 4);
            int sectorOffset = location >>> 8;
            int sectorCount = location & 0xFF;
            if (location == 0) {
                continue;
            }
            if (sectorOffset < 2 || sectorCount == 0
                    || ((long) sectorOffset + sectorCount) * SECTOR_BYTES > fileLength) {
                throw new IOException("Invalid Sanctuary of the Holy Name chunk location in " + source + " slot " + slot);
            }
            result.add(new ChunkLocation(slot, sectorOffset, sectorCount));
        }
        return result;
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24)
            | ((bytes[offset + 1] & 0xFF) << 16)
            | ((bytes[offset + 2] & 0xFF) << 8)
            | (bytes[offset + 3] & 0xFF);
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static void moveAtomically(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, destination);
        }
    }

    record Result(Path destination, int chunks, long sourceBytes, long outputBytes, long rawBytes,
                  long wallNanos, long readNanos, long decodeNanos, long patchNanos,
                  long encodeNanos, long writeNanos, boolean copied) {
    }

    record Validation(int chunks, long rawBytes, long wallNanos) {
    }

    private record ChunkLocation(int slot, int sectorOffset, int sectorCount) {
    }

    private static final class ChunkCodec implements AutoCloseable {
        private final Inflater inflater = new Inflater();
        private final Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        private byte[] input = new byte[64 * 1024];
        private byte[] raw = new byte[512 * 1024];
        private byte[] encoded = new byte[128 * 1024];

        private byte[] input(int length) throws IOException {
            input = ensureCapacity(input, length);
            return input;
        }

        private byte[] raw() {
            return raw;
        }

        private byte[] encoded(int compression) {
            return compression == 3 ? raw : encoded;
        }

        private int decode(int compression, int inputLength) throws IOException {
            return switch (compression) {
                case 1 -> decodeGzip(inputLength);
                case 2 -> decodeZlib(inputLength);
                case 3 -> decodeUncompressed(inputLength);
                default -> throw new IOException("Unsupported Sanctuary of the Holy Name chunk compression " + compression);
            };
        }

        private int encode(int compression, int rawLength) throws IOException {
            int length = switch (compression) {
                case 1 -> encodeGzip(rawLength, Deflater.BEST_SPEED);
                case 2 -> encodeZlib(rawLength, deflater);
                case 3 -> rawLength;
                default -> throw new IOException("Unsupported Sanctuary of the Holy Name chunk compression " + compression);
            };
            if (length <= MAX_INLINE_PAYLOAD || compression == 3) {
                return length;
            }
            // 快压可能把原本能内联的记录挤出 255 扇区。只重试一次，后续区块继续用快压。
            if (compression == 1) {
                return encodeGzip(rawLength, Deflater.DEFAULT_COMPRESSION);
            }
            Deflater normal = new Deflater();
            try {
                return encodeZlib(rawLength, normal);
            } finally {
                normal.end();
            }
        }

        private int decodeZlib(int inputLength) throws IOException {
            inflater.reset();
            inflater.setInput(input, 0, inputLength);
            int total = 0;
            try {
                while (!inflater.finished()) {
                    raw = ensureCapacity(raw, total + 64 * 1024);
                    int count = inflater.inflate(raw, total, raw.length - total);
                    if (count == 0) {
                        if (inflater.needsDictionary()) {
                            throw new IOException("Sanctuary of the Holy Name zlib chunk requires a dictionary");
                        }
                        if (inflater.needsInput()) {
                            throw new IOException("Sanctuary of the Holy Name zlib chunk ended before the stream finished");
                        }
                        throw new IOException("Sanctuary of the Holy Name zlib chunk made no decompression progress");
                    }
                    total += count;
                }
            } catch (DataFormatException exception) {
                throw new IOException("Invalid Sanctuary of the Holy Name zlib chunk", exception);
            }
            return total;
        }

        private int decodeGzip(int inputLength) throws IOException {
            int total = 0;
            try (GZIPInputStream stream = new GZIPInputStream(new ByteArrayInputStream(input, 0, inputLength))) {
                while (total < MAX_CHUNK_BYTES) {
                    raw = ensureCapacity(raw, Math.min(MAX_CHUNK_BYTES, total + 64 * 1024));
                    int count = stream.read(raw, total, raw.length - total);
                    if (count < 0) {
                        return total;
                    }
                    if (count == 0) {
                        throw new IOException("Sanctuary of the Holy Name gzip chunk made no decompression progress");
                    }
                    total += count;
                }
                // 达到上限还要校验流尾，恰好读满时无需再扩容。
                if (stream.read() != -1) {
                    throw new IOException("Sanctuary of the Holy Name gzip chunk exceeds the safe in-memory limit");
                }
                return total;
            }
        }

        private int decodeUncompressed(int inputLength) throws IOException {
            raw = ensureCapacity(raw, inputLength);
            System.arraycopy(input, 0, raw, 0, inputLength);
            return inputLength;
        }

        private int encodeZlib(int rawLength, Deflater deflater) throws IOException {
            deflater.reset();
            deflater.setInput(raw, 0, rawLength);
            deflater.finish();
            int total = 0;
            while (!deflater.finished()) {
                encoded = ensureCapacity(encoded, total + 64 * 1024);
                int count = deflater.deflate(encoded, total, encoded.length - total);
                if (count == 0) {
                    throw new IOException("Sanctuary of the Holy Name zlib chunk made no compression progress");
                }
                total += count;
            }
            return total;
        }

        private int encodeGzip(int rawLength, int level) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.max(8192, rawLength / 4));
            try (LevelGzipOutputStream stream = new LevelGzipOutputStream(bytes, level)) {
                stream.write(raw, 0, rawLength);
            }
            byte[] result = bytes.toByteArray();
            encoded = ensureCapacity(encoded, result.length);
            System.arraycopy(result, 0, encoded, 0, result.length);
            return result.length;
        }

        private static byte[] ensureCapacity(byte[] buffer, int required) throws IOException {
            if (required < 0 || required > MAX_CHUNK_BYTES) {
                throw new IOException("Sanctuary of the Holy Name chunk exceeds the safe in-memory limit: " + required);
            }
            if (buffer.length >= required) {
                return buffer;
            }
            int capacity = buffer.length;
            while (capacity < required) {
                capacity = Math.min(MAX_CHUNK_BYTES, Math.max(capacity + 1, capacity * 2));
                if (capacity == MAX_CHUNK_BYTES && capacity < required) {
                    throw new IOException("Sanctuary of the Holy Name chunk exceeds the safe in-memory limit: " + required);
                }
            }
            // 解压和压缩都可能在一条记录写到一半时扩容，必须保留已处理的前缀。
            return Arrays.copyOf(buffer, capacity);
        }

        @Override
        public void close() {
            inflater.end();
            deflater.end();
        }
    }

    private static final class LevelGzipOutputStream extends GZIPOutputStream {
        private LevelGzipOutputStream(ByteArrayOutputStream output, int level) throws IOException {
            super(output, 64 * 1024);
            def.setLevel(level);
        }
    }

    private static final class BinaryNbtRelocator {
        private static final int TAG_END = 0;
        private static final int TAG_BYTE = 1;
        private static final int TAG_SHORT = 2;
        private static final int TAG_INT = 3;
        private static final int TAG_LONG = 4;
        private static final int TAG_FLOAT = 5;
        private static final int TAG_DOUBLE = 6;
        private static final int TAG_BYTE_ARRAY = 7;
        private static final int TAG_STRING = 8;
        private static final int TAG_LIST = 9;
        private static final int TAG_COMPOUND = 10;
        private static final int TAG_INT_ARRAY = 11;
        private static final int TAG_LONG_ARRAY = 12;
        private static final int ROOT_CONTEXT = 1;
        private static final int POSITION_CONTEXT = 2;
        private static final int MAX_DEPTH = 64;
        private static final byte[] X_POS = "xPos".getBytes(StandardCharsets.UTF_8);
        private static final byte[] Z_POS = "zPos".getBytes(StandardCharsets.UTF_8);
        private static final byte[] DATA_VERSION = "DataVersion".getBytes(StandardCharsets.UTF_8);
        private static final byte[] STATUS = "Status".getBytes(StandardCharsets.UTF_8);
        private static final byte[] FULL_STATUS = "minecraft:full".getBytes(StandardCharsets.UTF_8);
        private static final byte[] BLOCK_ENTITIES = "block_entities".getBytes(StandardCharsets.UTF_8);
        private static final byte[] BLOCK_TICKS = "block_ticks".getBytes(StandardCharsets.UTF_8);
        private static final byte[] FLUID_TICKS = "fluid_ticks".getBytes(StandardCharsets.UTF_8);
        private static final byte[] X = "x".getBytes(StandardCharsets.UTF_8);
        private static final byte[] Z = "z".getBytes(StandardCharsets.UTF_8);

        private byte[] data;
        private int limit;
        private int position;
        private int nameOffset;
        private int nameLength;
        private int expectedX;
        private int expectedZ;
        private int dataVersion;
        private int offsetChunksX;
        private int offsetChunksZ;
        private boolean foundX;
        private boolean foundZ;
        private boolean foundDataVersion;
        private boolean foundStatus;

        private void relocate(byte[] bytes, int length, int sourceX, int sourceZ, int expectedDataVersion,
                              int chunkOffsetX, int chunkOffsetZ) throws IOException {
            data = bytes;
            limit = length;
            position = 0;
            expectedX = sourceX;
            expectedZ = sourceZ;
            dataVersion = expectedDataVersion;
            offsetChunksX = chunkOffsetX;
            offsetChunksZ = chunkOffsetZ;
            foundX = false;
            foundZ = false;
            foundDataVersion = false;
            foundStatus = false;
            if (readUnsignedByte() != TAG_COMPOUND) {
                throw error("Root tag is not a compound");
            }
            readName();
            parseCompound(ROOT_CONTEXT, 0);
            if (!foundX || !foundZ || !foundDataVersion || !foundStatus) {
                throw error("Required chunk metadata is missing");
            }
            if (position != limit) {
                throw error("Trailing bytes remain after the root compound");
            }
        }

        private void parseCompound(int context, int depth) throws IOException {
            requireDepth(depth);
            while (true) {
                int type = readUnsignedByte();
                if (type == TAG_END) {
                    return;
                }
                readName();
                if (context == ROOT_CONTEXT && type == TAG_INT && nameEquals(X_POS)) {
                    int valueOffset = position;
                    int value = readInt();
                    if (value != expectedX || foundX) {
                        throw error("Unexpected or duplicate xPos " + value + ", expected " + expectedX);
                    }
                    writeInt(valueOffset, value + offsetChunksX);
                    foundX = true;
                } else if (context == ROOT_CONTEXT && type == TAG_INT && nameEquals(Z_POS)) {
                    int valueOffset = position;
                    int value = readInt();
                    if (value != expectedZ || foundZ) {
                        throw error("Unexpected or duplicate zPos " + value + ", expected " + expectedZ);
                    }
                    writeInt(valueOffset, value + offsetChunksZ);
                    foundZ = true;
                } else if (context == ROOT_CONTEXT && type == TAG_INT && nameEquals(DATA_VERSION)) {
                    int value = readInt();
                    if (value != dataVersion || foundDataVersion) {
                        throw error("Unexpected or duplicate DataVersion " + value + ", expected " + dataVersion);
                    }
                    foundDataVersion = true;
                } else if (context == ROOT_CONTEXT && type == TAG_STRING && nameEquals(STATUS)) {
                    if (!readStringEquals(FULL_STATUS) || foundStatus) {
                        throw error("Chunk status is not minecraft:full or is duplicated");
                    }
                    foundStatus = true;
                } else if (context == ROOT_CONTEXT && type == TAG_LIST && isPositionList()) {
                    parsePositionList(depth + 1);
                } else if (context == POSITION_CONTEXT && type == TAG_INT && nameEquals(X)) {
                    int valueOffset = position;
                    writeInt(valueOffset, readInt() + offsetChunksX * 16);
                } else if (context == POSITION_CONTEXT && type == TAG_INT && nameEquals(Z)) {
                    int valueOffset = position;
                    writeInt(valueOffset, readInt() + offsetChunksZ * 16);
                } else {
                    skipPayload(type, depth + 1);
                }
            }
        }

        private void parsePositionList(int depth) throws IOException {
            requireDepth(depth);
            int elementType = readUnsignedByte();
            int length = readLength("list");
            if (elementType == TAG_COMPOUND) {
                for (int index = 0; index < length; index++) {
                    parseCompound(POSITION_CONTEXT, depth + 1);
                }
                return;
            }
            for (int index = 0; index < length; index++) {
                skipPayload(elementType, depth + 1);
            }
        }

        private void skipPayload(int type, int depth) throws IOException {
            requireDepth(depth);
            switch (type) {
                case TAG_BYTE -> skip(1);
                case TAG_SHORT -> skip(2);
                case TAG_INT, TAG_FLOAT -> skip(4);
                case TAG_LONG, TAG_DOUBLE -> skip(8);
                case TAG_BYTE_ARRAY -> skipArray(readLength("byte array"), 1);
                case TAG_STRING -> skip(readUnsignedShort());
                case TAG_LIST -> {
                    int elementType = readUnsignedByte();
                    int length = readLength("list");
                    for (int index = 0; index < length; index++) {
                        skipPayload(elementType, depth + 1);
                    }
                }
                case TAG_COMPOUND -> skipCompound(depth + 1);
                case TAG_INT_ARRAY -> skipArray(readLength("int array"), 4);
                case TAG_LONG_ARRAY -> skipArray(readLength("long array"), 8);
                default -> throw error("Unsupported NBT tag type " + type);
            }
        }

        private void skipCompound(int depth) throws IOException {
            requireDepth(depth);
            while (true) {
                int type = readUnsignedByte();
                if (type == TAG_END) {
                    return;
                }
                readName();
                skipPayload(type, depth + 1);
            }
        }

        private boolean isPositionList() {
            return nameEquals(BLOCK_ENTITIES) || nameEquals(BLOCK_TICKS) || nameEquals(FLUID_TICKS);
        }

        private void readName() throws IOException {
            nameLength = readUnsignedShort();
            nameOffset = position;
            skip(nameLength);
        }

        private boolean nameEquals(byte[] expected) {
            if (nameLength != expected.length) {
                return false;
            }
            for (int index = 0; index < expected.length; index++) {
                if (data[nameOffset + index] != expected[index]) {
                    return false;
                }
            }
            return true;
        }

        private boolean readStringEquals(byte[] expected) throws IOException {
            int length = readUnsignedShort();
            if (length != expected.length) {
                skip(length);
                return false;
            }
            require(length);
            boolean matches = true;
            for (int index = 0; index < length; index++) {
                matches &= data[position + index] == expected[index];
            }
            position += length;
            return matches;
        }

        private int readUnsignedByte() throws IOException {
            require(1);
            return data[position++] & 0xFF;
        }

        private int readUnsignedShort() throws IOException {
            require(2);
            int value = ((data[position] & 0xFF) << 8) | (data[position + 1] & 0xFF);
            position += 2;
            return value;
        }

        private int readInt() throws IOException {
            require(4);
            int value = ((data[position] & 0xFF) << 24)
                | ((data[position + 1] & 0xFF) << 16)
                | ((data[position + 2] & 0xFF) << 8)
                | (data[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        private int readLength(String kind) throws IOException {
            int length = readInt();
            if (length < 0) {
                throw error("Negative " + kind + " length " + length);
            }
            return length;
        }

        private void writeInt(int offset, int value) {
            data[offset] = (byte) (value >>> 24);
            data[offset + 1] = (byte) (value >>> 16);
            data[offset + 2] = (byte) (value >>> 8);
            data[offset + 3] = (byte) value;
        }

        private void skipArray(int length, int elementBytes) throws IOException {
            long bytes = (long) length * elementBytes;
            if (bytes > Integer.MAX_VALUE) {
                throw error("NBT array exceeds the supported size");
            }
            skip((int) bytes);
        }

        private void skip(int bytes) throws IOException {
            require(bytes);
            position += bytes;
        }

        private void require(int bytes) throws IOException {
            if (bytes < 0 || position > limit - bytes) {
                throw error("NBT payload is truncated");
            }
        }

        private void requireDepth(int depth) throws IOException {
            if (depth > MAX_DEPTH) {
                throw error("NBT nesting exceeds " + MAX_DEPTH);
            }
        }

        private IOException error(String message) {
            return new IOException(message + " at byte " + position);
        }
    }
}
