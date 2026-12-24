package com.littlekt.wgpu

import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT

/** Hands out zeroed native memory that lives as long as its [arena]. */
public class MemoryAllocator(public val arena: Arena) : AutoCloseable {

    /** Memory that only the current thread can use, until [close]. */
    public constructor() : this(Arena.ofConfined())

    public fun allocate(size: Long, alignment: Long = 8L): MemorySegment = arena.allocate(size, alignment)

    /** @return [value] as UTF-8 followed by a `0`. */
    public fun allocateFrom(value: String): MemorySegment = arena.allocateFrom(value)

    public fun allocateFrom(values: IntArray): MemorySegment = arena.allocateFrom(JAVA_INT, *values)

    public fun allocateFrom(values: ByteArray): MemorySegment = arena.allocateFrom(JAVA_BYTE, *values)

    /** @return an array with the addresses of [values]. */
    public fun allocateAddresses(values: List<MemorySegment>): MemorySegment {
        val array = arena.allocate(ADDRESS, values.size.toLong())
        for (i in values.indices) array.setAtIndex(ADDRESS, i.toLong(), values[i])
        return array
    }

    override fun close() {
        arena.close()
    }
}

/** Never freed and can be used from any thread. */
public val globalMemory: MemoryAllocator = MemoryAllocator(Arena.global())

/** Runs [block] with memory that is freed when it returns. */
public inline fun <R> memoryScope(block: (MemoryAllocator) -> R): R = MemoryAllocator().use(block)

/** Points this at a UTF-8 copy of [value]. */
public fun WGPUStringView.set(allocator: MemoryAllocator, value: String) {
    val text = allocator.allocateFrom(value)
    data = text
    length = (text.byteSize() - 1).toULong()
}

/** @return the text, or an empty one if there is none. */
public fun WGPUStringView.text(): String {
    val data = data ?: return ""
    if (length == WGPU_STRLEN) return data.reinterpret(Long.MAX_VALUE).getString(0)
    return String(data.reinterpret(length.toLong()).toArray(JAVA_BYTE), Charsets.UTF_8)
}

/** A string of this length ends at its first `0`. */
public const val WGPU_STRLEN: ULong = ULong.MAX_VALUE

@PublishedApi
internal fun MemorySegment.orNull(): MemorySegment? = if (address() == 0L) null else this
