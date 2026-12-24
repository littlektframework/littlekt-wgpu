package com.littlekt.wgpu;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Loads the native library. It happens by itself the first time a function is called, or up front with {@link #load()}.
 * <p>
 * Set the {@code littlekt.wgpu.library} system property to the path of a library to use it instead of the bundled one.
 */
public final class LibraryLoader {
    private static final String PROPERTY = "littlekt.wgpu.library";

    private LibraryLoader() {}

    private static final class Library {
        static final Path PATH = locate();
        static final SymbolLookup SYMBOLS = SymbolLookup.libraryLookup(PATH, Arena.global());
    }

    /** Loads the library if it isn't already. */
    public static void load() {
        Library.SYMBOLS.find("wgpuCreateInstance").orElseThrow();
    }

    /** @return the file the library was loaded from. */
    public static Path path() {
        return Library.PATH;
    }

    static MethodHandle downcall(String name, FunctionDescriptor descriptor) {
        MemorySegment symbol = Library.SYMBOLS.find(name)
            .orElseThrow(() -> new UnsatisfiedLinkError("Unable to find " + name + " in " + Library.PATH));
        return Linker.nativeLinker().downcallHandle(symbol, descriptor);
    }

    static MemorySegment upcall(
        MethodHandles.Lookup lookup, Class<?> owner, String name, Object callback, MethodType type,
        FunctionDescriptor descriptor, Arena arena
    ) {
        try {
            MethodHandle handle = lookup.findStatic(owner, name, type).bindTo(callback);
            return Linker.nativeLinker().upcallStub(handle, descriptor, arena);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path locate() {
        String custom = System.getProperty(PROPERTY);
        if (custom != null) return Path.of(custom).toAbsolutePath();

        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String file;
        String platform;
        if (os.contains("win")) {
            platform = "windows";
            file = "littlekt_wgpu.dll";
        } else if (os.contains("mac") || os.contains("darwin")) {
            platform = "macos";
            file = "liblittlekt_wgpu.dylib";
        } else if (os.contains("linux")) {
            platform = "linux";
            file = "liblittlekt_wgpu.so";
        } else {
            throw new UnsatisfiedLinkError("Unsupported operating system: " + os);
        }
        String arch = switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> throw new UnsatisfiedLinkError("Unsupported architecture: " + System.getProperty("os.arch"));
        };
        String resource = "/com/littlekt/wgpu/natives/" + platform + "-" + arch + "/" + file;
        try (InputStream input = LibraryLoader.class.getResourceAsStream(resource)) {
            if (input == null) throw new UnsatisfiedLinkError("No library for " + platform + "-" + arch + " at " + resource);
            return extract(input.readAllBytes(), file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path extract(byte[] bytes, String file) throws IOException {
        String user = System.getProperty("user.name").replaceAll("[^A-Za-z0-9._-]", "_");
        Path directory = Path.of(System.getProperty("java.io.tmpdir"), "littlekt-wgpu-" + user, hash(bytes));
        Path target = directory.resolve(file);
        if (matches(target, bytes)) return target;

        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "wgpu", ".tmp");
        try {
            Files.write(temporary, bytes);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // Another process may have the same file open already.
            if (!matches(target, bytes)) throw e;
        } finally {
            Files.deleteIfExists(temporary);
        }
        return target;
    }

    private static boolean matches(Path path, byte[] bytes) throws IOException {
        return Files.isRegularFile(path) && Files.size(path) == bytes.length && Arrays.equals(Files.readAllBytes(path), bytes);
    }

    private static String hash(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
