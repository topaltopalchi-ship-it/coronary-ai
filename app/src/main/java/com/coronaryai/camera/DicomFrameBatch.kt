package com.coronaryai.camera

/**
 * Owns DICOM preview frames while they are queued or being analyzed.
 * Replacing a selection closes the owner, but active analysis leases keep
 * the bitmaps alive until their finally block releases the lease.
 */
class DicomFrameBatch(frames: List<CapturedFrame>) {
    val frames: List<CapturedFrame> = frames.toList()

    private var ownerClosed = false
    private var activeLeases = 0
    private var recycled = false

    @Synchronized
    fun acquire(): Lease {
        check(!ownerClosed) { "DICOM frame batch is no longer available." }
        check(!recycled) { "DICOM frame batch has already been recycled." }
        activeLeases += 1
        return Lease(this)
    }

    @Synchronized
    fun closeOwner() {
        if (ownerClosed) return
        ownerClosed = true
        recycleIfUnused()
    }

    @Synchronized
    private fun releaseLease() {
        check(activeLeases > 0) { "DICOM frame lease released more than once." }
        activeLeases -= 1
        recycleIfUnused()
    }

    private fun recycleIfUnused() {
        if (!ownerClosed || activeLeases != 0 || recycled) return
        recycled = true
        frames.forEach { frame ->
            if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
        }
    }

    class Lease internal constructor(private val batch: DicomFrameBatch) : AutoCloseable {
        private var closed = false

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            batch.releaseLease()
        }
    }
}
