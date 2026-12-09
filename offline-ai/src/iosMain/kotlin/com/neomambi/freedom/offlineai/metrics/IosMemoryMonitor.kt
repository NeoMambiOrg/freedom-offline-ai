// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.metrics

import com.neomambi.freedom.offlineai.metrics.MemoryMonitor
import com.neomambi.freedom.offlineai.metrics.MemorySnapshot
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.Foundation.NSProcessInfo
import platform.darwin.HOST_VM_INFO64
import platform.darwin.KERN_SUCCESS
import platform.darwin.host_statistics64
import platform.darwin.mach_host_self
import platform.darwin.vm_kernel_page_size
import platform.darwin.vm_statistics64_data_t
import platform.darwin.TASK_VM_INFO
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_vm_info_data_t

/**
 * The app's `phys_footprint` (what jetsam counts against the app), the
 * device's physical memory and its free + inactive pages (`host_statistics64`),
 * which iOS can hand out without killing anything.
 */
@OptIn(ExperimentalForeignApi::class)
class IosMemoryMonitor : MemoryMonitor {

    override fun snapshot(): MemorySnapshot? {
        val footprint = physFootprint() ?: return null
        val total = NSProcessInfo.processInfo.physicalMemory.toLong()
        val available = deviceAvailable() ?: (total - footprint).coerceAtLeast(0L)
        return MemorySnapshot(
            appUsedBytes = footprint,
            deviceTotalBytes = total,
            deviceAvailableBytes = available,
        )
    }

    private fun deviceAvailable(): Long? = memScoped {
        val stats = alloc<vm_statistics64_data_t>()
        val count = alloc<mach_msg_type_number_tVar>()
        count.value = (sizeOf<vm_statistics64_data_t>() / Int.SIZE_BYTES).toUInt()
        val kr = host_statistics64(mach_host_self(), HOST_VM_INFO64, stats.ptr.reinterpret(), count.ptr)
        if (kr != KERN_SUCCESS) return@memScoped null
        (stats.free_count.toLong() + stats.inactive_count.toLong()) * vm_kernel_page_size.toLong()
    }

    private fun physFootprint(): Long? = memScoped {
        val vmInfo = alloc<task_vm_info_data_t>()
        val count = alloc<mach_msg_type_number_tVar>()
        count.value = (sizeOf<task_vm_info_data_t>() / Int.SIZE_BYTES).toUInt()
        val kr = task_info(mach_task_self_, TASK_VM_INFO.toUInt(), vmInfo.ptr.reinterpret(), count.ptr)
        if (kr != KERN_SUCCESS) null else vmInfo.phys_footprint.toLong()
    }
}
