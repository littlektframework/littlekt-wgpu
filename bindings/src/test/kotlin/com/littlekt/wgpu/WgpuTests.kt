package com.littlekt.wgpu

import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.Properties
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val COUNT = 64
private const val SIZE = COUNT * 4L

private const val SHADER =
    """
@group(0) @binding(0) var<storage, read_write> values: array<u32>;

@compute @workgroup_size(1)
fn main(@builtin(global_invocation_id) id: vec3u) {
    values[id.x] = values[id.x] * 2u + 1u;
}
"""

class WgpuTests {

    @Test
    fun libraryIsTheVersionInThePinFile() {
        val pin = Properties().apply { File("../wgpu-pin.env").reader().use(::load) }
        val (major, minor, patch) = pin.getProperty("WGPU_VERSION").trim().split(".").map { it.toInt() }
        val version = wgpuGetVersion().toInt()
        assertEquals(listOf(major, minor, patch), listOf(version ushr 24, (version shr 16) and 0xFF, (version shr 8) and 0xFF))
    }

    @Test
    fun stringsKeepTheirText() = memoryScope { scope ->
        val view = WGPUStringView.allocate(scope)
        assertEquals("", view.text())
        view.set(scope, "größe ✓")
        assertEquals("größe ✓", view.text())
        view.length = WGPU_STRLEN
        assertEquals("größe ✓", view.text())
    }

    @Test
    fun errorsReachTheCallback() = withDevice { device, errors ->
        memoryScope { scope ->
            val descriptor = WGPUBufferDescriptor.allocate(scope)
            descriptor.size = 16uL
            descriptor.usage = WGPUBufferUsage_MapRead or WGPUBufferUsage_MapWrite or WGPUBufferUsage_Storage
            wgpuDeviceCreateBuffer(device, descriptor)?.let(::wgpuBufferRelease)
        }
        assertTrue(errors.isNotEmpty())
        errors.clear()
    }

    @Test
    fun computeShaderRuns() = withDevice { device, _ ->
        memoryScope { scope ->
            val queue = assertNotNull(wgpuDeviceGetQueue(device))
            val storage =
                createBuffer(device, WGPUBufferUsage_Storage or WGPUBufferUsage_CopySrc or WGPUBufferUsage_CopyDst)
            val output = createBuffer(device, WGPUBufferUsage_MapRead or WGPUBufferUsage_CopyDst)
            val input = scope.allocateFrom(IntArray(COUNT) { it })
            wgpuQueueWriteBuffer(queue, storage, 0uL, input, SIZE.toULong())

            val source = WGPUShaderSourceWGSL.allocate(scope)
            source.chain.sType = WGPUSType_ShaderSourceWGSL
            source.code.set(scope, SHADER)
            val moduleDescriptor = WGPUShaderModuleDescriptor.allocate(scope)
            moduleDescriptor.nextInChain = source.handler
            val module = assertNotNull(wgpuDeviceCreateShaderModule(device, moduleDescriptor))

            val pipelineDescriptor = WGPUComputePipelineDescriptor.allocate(scope)
            pipelineDescriptor.compute.module = module
            pipelineDescriptor.compute.entryPoint.set(scope, "main")
            val pipeline = assertNotNull(wgpuDeviceCreateComputePipeline(device, pipelineDescriptor))
            val layout = assertNotNull(wgpuComputePipelineGetBindGroupLayout(pipeline, 0u))

            val groupDescriptor = WGPUBindGroupDescriptor.allocate(scope)
            groupDescriptor.layout = layout
            groupDescriptor.entryCount = 1uL
            groupDescriptor.entries =
                WGPUBindGroupEntry.allocateArray(scope, 1u) { _, entry ->
                    entry.buffer = storage
                    entry.size = SIZE.toULong()
                }
            val group = assertNotNull(wgpuDeviceCreateBindGroup(device, groupDescriptor))

            val encoder = assertNotNull(wgpuDeviceCreateCommandEncoder(device, null))
            val pass = assertNotNull(wgpuCommandEncoderBeginComputePass(encoder, null))
            wgpuComputePassEncoderSetPipeline(pass, pipeline)
            wgpuComputePassEncoderSetBindGroup(pass, 0u, group, 0uL, null)
            wgpuComputePassEncoderDispatchWorkgroups(pass, COUNT.toUInt(), 1u, 1u)
            wgpuComputePassEncoderEnd(pass)
            wgpuComputePassEncoderRelease(pass)
            wgpuCommandEncoderCopyBufferToBuffer(encoder, storage, 0uL, output, 0uL, SIZE.toULong())
            val commands = assertNotNull(wgpuCommandEncoderFinish(encoder, null))
            wgpuQueueSubmit(queue, 1uL, scope.allocateAddresses(listOf(commands.handler)))

            var status: WGPUMapAsyncStatus? = null
            val info = WGPUBufferMapCallbackInfo.allocate(scope)
            info.mode = WGPUCallbackMode_AllowSpontaneous
            info.callback = WGPUBufferMapCallback.allocate(scope) { result, _, _, _ -> status = result }
            wgpuBufferMapAsync(output, WGPUMapMode_Read, 0uL, SIZE.toULong(), info)
            wgpuDevicePoll(device, true, null)
            assertEquals(WGPUMapAsyncStatus_Success, status)

            val mapped = assertNotNull(wgpuBufferGetConstMappedRange(output, 0uL, SIZE.toULong())).reinterpret(SIZE)
            assertContentEquals(IntArray(COUNT) { it * 2 + 1 }, mapped.toArray(JAVA_INT))
            wgpuBufferUnmap(output)

            wgpuCommandBufferRelease(commands)
            wgpuCommandEncoderRelease(encoder)
            wgpuBindGroupRelease(group)
            wgpuBindGroupLayoutRelease(layout)
            wgpuComputePipelineRelease(pipeline)
            wgpuShaderModuleRelease(module)
            wgpuBufferRelease(output)
            wgpuBufferRelease(storage)
            wgpuQueueRelease(queue)
        }
    }

    private fun createBuffer(device: WGPUDevice, usage: WGPUBufferUsage): WGPUBuffer = memoryScope { scope ->
        val descriptor = WGPUBufferDescriptor.allocate(scope)
        descriptor.size = SIZE.toULong()
        descriptor.usage = usage
        assertNotNull(wgpuDeviceCreateBuffer(device, descriptor))
    }

    private fun withDevice(block: (device: WGPUDevice, errors: MutableList<String>) -> Unit) {
        val instance = assertNotNull(wgpuCreateInstance(null))
        val errors = mutableListOf<String>()
        memoryScope { scope ->
            val adapter = requestAdapter(scope, instance)
            val adapterInfo = WGPUAdapterInfo.allocate(scope)
            wgpuAdapterGetInfo(adapter, adapterInfo)
            println("adapter: ${adapterInfo.device.text()}, backend ${adapterInfo.backendType}")
            wgpuAdapterInfoFreeMembers(adapterInfo)

            var device: WGPUDevice? = null
            val info = WGPURequestDeviceCallbackInfo.allocate(scope)
            info.mode = WGPUCallbackMode_AllowSpontaneous
            info.callback =
                WGPURequestDeviceCallback.allocate(scope) { status, result, message, _, _ ->
                    assertEquals(WGPURequestDeviceStatus_Success, status, message.text())
                    device = result
                }
            val descriptor = WGPUDeviceDescriptor.allocate(scope)
            descriptor.uncapturedErrorCallbackInfo.callback =
                WGPUUncapturedErrorCallback.allocate(scope) { _, _, message, _, _ -> errors += message.text() }
            wgpuAdapterRequestDevice(adapter, descriptor, info)

            val created = assertNotNull(device)
            block(created, errors)
            assertTrue(errors.isEmpty(), errors.joinToString("\n"))
            wgpuDeviceRelease(created)
            wgpuAdapterRelease(adapter)
        }
        wgpuInstanceRelease(instance)
    }

    /** The default adapter, or a software one on machines without a GPU. */
    private fun requestAdapter(scope: MemoryAllocator, instance: WGPUInstance): WGPUAdapter {
        for (fallback in listOf(false, true)) {
            var adapter: WGPUAdapter? = null
            val options = WGPURequestAdapterOptions.allocate(scope)
            options.forceFallbackAdapter = fallback
            val info = WGPURequestAdapterCallbackInfo.allocate(scope)
            info.mode = WGPUCallbackMode_AllowSpontaneous
            info.callback = WGPURequestAdapterCallback.allocate(scope) { status, result, message, _, _ ->
                adapter = result
            }
            wgpuInstanceRequestAdapter(instance, options, info)
            adapter?.let { return it }
        }
        error("No adapter")
    }
}
