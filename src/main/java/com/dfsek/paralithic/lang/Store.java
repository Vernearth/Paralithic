package com.dfsek.paralithic.lang;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;


/**
 * The classes of expressions in one file of a folder, for the next start not to make them again. The file has the name of this version of the
 * compiler, and each class the one of what it calculates, so one that is not the same is never found. What can't be read is made again.
 */
final class Store {
    private static final Duration OLD = Duration.ofDays(30);
    /** Above this it is mostly what packs do not have any more: it starts again. */
    private static final long MOST = 64L << 20;
    private static final int LARGEST = 4 << 20, SUM = 32;
    private static final String END = ".expressions";
    private static volatile Store now = null;

    /** @param objects for each object of the class the node it comes from, or -n for a column of n values */
    record Made(String name, byte[] bytes, int[] objects) {
    }

    private final byte[] version;
    private final Map<String, byte[]> known = new Object2ObjectOpenHashMap<>();
    /** Null when another program has the file: then it is only read. */
    private FileChannel file;

    private Store(byte[] version) {
        this.version = version;
    }

    static Store now() {
        return now;
    }

    /** @param folder only for this, or null to stop using one */
    static synchronized void use(Path folder) throws IOException {
        Store before = now;
        now = null;
        if(before != null) before.close();
        if(folder == null) return;
        Files.createDirectories(folder);
        MessageDigest digest = digest();
        for(Class<?> part : List.of(Codegen.class, Column.class, CompiledExpression.class, Graph.class, Graph.Op.class, Graph.Node.class, Lib.class, LowRes.class,
            Params.Param.class, Route.class, Bridge.class, Quick.class, Shared.class, Store.class, Functions.class)) {
            String name = part.getName();
            try(InputStream in = part.getResourceAsStream(name.substring(name.lastIndexOf('.') + 1) + ".class")) {
                if(in == null) throw new IOException("Could not read " + name);
                digest.update(in.readAllBytes());
            }
        }
        Store store = new Store(digest.digest());
        Path file = folder.resolve(HexFormat.of().formatHex(store.version, 0, 8) + END);
        try(DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*" + END)) {
            // Of other versions, that nobody used for long.
            Instant limit = Instant.now().minus(OLD);
            for(Path other : files) if(!other.equals(file) && Files.getLastModifiedTime(other).toInstant().isBefore(limit)) Files.deleteIfExists(other);
        }
        store.open(file);
        now = store;
    }

    private void open(Path path) throws IOException {
        FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        FileLock lock;
        try {
            lock = channel.tryLock();
        } catch(OverlappingFileLockException e) {
            lock = null;
        }
        if(lock == null) {
            channel.close();
            return;
        }
        if(channel.size() > MOST) channel.truncate(0);
        byte[] all = new byte[(int) channel.size()];
        ByteBuffer to = ByteBuffer.wrap(all);
        while(to.hasRemaining() && channel.read(to) >= 0) {
        }
        MessageDigest digest = digest();
        int at = 0;
        while(at + 4 + SUM * 2 <= all.length) {
            int size = ByteBuffer.wrap(all, at, 4).getInt(), end = at + 4 + SUM + size;
            if(size < 0 || size > LARGEST || end + SUM > all.length) break;
            digest.update(all, at, 4 + SUM + size);
            if(!Arrays.equals(digest.digest(), 0, SUM, all, end, end + SUM)) break;
            known.put(HexFormat.of().formatHex(all, at + 4, at + 4 + SUM), Arrays.copyOfRange(all, at + 4 + SUM, end));
            at = end + SUM;
        }
        // The rest is not whole, as after the computer went off: what comes next goes over it.
        channel.truncate(at);
        channel.position(at);
        file = channel;
    }

    private synchronized void close() throws IOException {
        if(file != null) file.close();
        file = null;
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch(NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String key(long[] shape, List<String> objects) {
        MessageDigest digest = digest();
        try(DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest), 1 << 13))) {
            out.write(version);
            for(long part : shape) out.writeLong(part);
            for(String object : objects) out.write((object + "\n").getBytes(StandardCharsets.UTF_8));
        } catch(IOException e) {
            throw new UncheckedIOException(e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Null when it is not there. */
    synchronized Made read(String key) {
        byte[] body = known.get(key);
        if(body == null) return null;
        try(DataInputStream in = new DataInputStream(new ByteArrayInputStream(body))) {
            String name = in.readUTF();
            int[] objects = new int[in.readInt()];
            for(int i = 0; i < objects.length; i++) objects[i] = in.readInt();
            return new Made(name, in.readAllBytes(), objects);
        } catch(IOException e) {
            return null;
        }
    }

    /** Without it everything still works, so nothing here is an error. */
    synchronized void write(String key, Made made) {
        if(file == null || known.containsKey(key)) return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF(made.name());
            out.writeInt(made.objects().length);
            for(int object : made.objects()) out.writeInt(object);
            out.write(made.bytes());
            byte[] body = bytes.toByteArray();
            if(body.length > LARGEST) return;
            ByteBuffer all = ByteBuffer.allocate(4 + SUM * 2 + body.length).putInt(body.length).put(HexFormat.of().parseHex(key)).put(body);
            MessageDigest digest = digest();
            digest.update(all.array(), 0, all.position());
            all.put(digest.digest()).flip();
            while(all.hasRemaining()) file.write(all);
            known.put(key, body);
        } catch(IOException e) {
            try {
                close();
            } catch(IOException ignored) {
                // It only stops being used.
            }
        }
    }
}
