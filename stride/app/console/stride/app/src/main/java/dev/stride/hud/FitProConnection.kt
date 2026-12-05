package dev.stride.hud

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log

/**
 * USB transport to the brainboard.
 *
 * The board is request/response: write a frame to the OUT endpoint, then read
 * the reply from IN. It never speaks unprompted, so every exchange is driven
 * from here.
 *
 * STAGE 1.5 PATCH (treadmillUpdate): added stalled-pipe recovery in exchange().
 * On a Gen 5 board, a burst of incline writes could halt the interrupt OUT
 * endpoint; the stock code then retried the same frame forever, so no further
 * command — including the on-screen STOP — reached the board. See
 * stride/FIRST-RUN-RESULTS.md. The fix clears the endpoint halt (and, if that
 * is not enough, reopens the device) so writes resume and STOP always lands.
 */
class FitProConnection(private val context: Context) {

    companion object {
        const val TAG = "Stride"
        const val VID = 0x213c
        const val PID = 0x0002
        private const val READ_TIMEOUT_MS = 1000   // ResponseTimeoutMs in iFit
        private const val WRITE_TIMEOUT_MS = 200
        // USB standard CLEAR_FEATURE(ENDPOINT_HALT) to unstick a stalled pipe.
        // bmRequestType = host->device | standard | recipient=endpoint = 0x02;
        // the target endpoint is named by wIndex (its address), so the same
        // request type clears either direction.
        private const val RT_CLEAR_ENDPOINT = 0x02
        private const val REQ_CLEAR_FEATURE = 0x01
        private const val FEATURE_ENDPOINT_HALT = 0x00
    }

    private var connection: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    // Kept so a wedged pipe can be fully reopened without going back to the
    // activity for the UsbDevice.
    private var device: UsbDevice? = null

    val isOpen: Boolean get() = connection != null

    fun findDevice(): UsbDevice? {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return manager.deviceList.values.firstOrNull { it.vendorId == VID && it.productId == PID }
    }

    fun hasPermission(device: UsbDevice): Boolean {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return manager.hasPermission(device)
    }

    /** Claim interface 0 and locate the interrupt endpoints. */
    fun open(device: UsbDevice): String? {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val conn = manager.openDevice(device) ?: return "openDevice() null — another app holds it"

        for (i in 0 until device.interfaceCount) {
            val candidate = device.getInterface(i)
            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (e in 0 until candidate.endpointCount) {
                val ep = candidate.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
            }
            if (inEp != null && outEp != null) {
                if (!conn.claimInterface(candidate, true)) {
                    conn.close()
                    return "claimInterface() failed"
                }
                connection = conn; iface = candidate; epIn = inEp; epOut = outEp
                this.device = device
                return null
            }
        }
        conn.close()
        return "no interrupt IN+OUT pair found"
    }

    fun close() {
        iface?.let { connection?.releaseInterface(it) }
        connection?.close()
        connection = null; iface = null; epIn = null; epOut = null
        // `device` is intentionally retained so reopen() can use it.
    }

    /**
     * Send a frame and read the reply. Returns null on timeout or if not open.
     * Not synchronised — call from a single worker thread.
     *
     * On a write failure the OUT pipe has almost certainly stalled; we recover
     * it in place (clear halt, then reopen) and retry, rather than returning a
     * failure the poll loop would spin on forever.
     */
    fun exchange(frame: ByteArray): ByteArray? {
        if (connection == null || epOut == null || epIn == null) return null

        var sent = writeOnce(frame)
        if (sent < 0) {
            // Stalled interrupt OUT pipe. Retrying the same frame on a halted
            // pipe fails forever — which once left the belt running with STOP
            // unable to reach the board. Clear the halt and retry; if still
            // stuck, reopen the device and retry once more.
            Log.w(TAG, "write stalled, recovering: ${FitPro.hex(frame)}")
            clearHalt(epOut); clearHalt(epIn)
            sent = writeOnce(frame)
            if (sent < 0 && reopen()) sent = writeOnce(frame)
            if (sent < 0) {
                Log.w(TAG, "write failed (unrecovered): ${FitPro.hex(frame)}")
                return null
            }
            Log.i(TAG, "write pipe recovered")
        }

        val buf = ByteArray(FitPro.MAX_MSG)
        val n = connection?.bulkTransfer(epIn, buf, buf.size, READ_TIMEOUT_MS) ?: return null
        if (n <= 0) return null
        return buf.copyOf(n)
    }

    private fun writeOnce(frame: ByteArray): Int {
        val conn = connection ?: return -1
        val out = epOut ?: return -1
        return conn.bulkTransfer(out, frame, frame.size, WRITE_TIMEOUT_MS)
    }

    /** USB CLEAR_FEATURE(ENDPOINT_HALT): the standard way to unstick a stall. */
    private fun clearHalt(ep: UsbEndpoint?) {
        val conn = connection ?: return
        val address = ep?.address ?: return
        val r = conn.controlTransfer(
            RT_CLEAR_ENDPOINT, REQ_CLEAR_FEATURE, FEATURE_ENDPOINT_HALT,
            address, null, 0, WRITE_TIMEOUT_MS,
        )
        Log.i(TAG, "clearHalt ep=0x%02X -> %d".format(address, r))
    }

    /**
     * Close and re-claim the device — the stronger reset for when clearing the
     * halt is not enough. The USB permission granted this session still holds,
     * so openDevice() succeeds without another prompt.
     */
    private fun reopen(): Boolean {
        val dev = device ?: return false
        close()
        val err = open(dev)
        if (err != null) {
            Log.w(TAG, "reopen failed: $err")
            return false
        }
        Log.i(TAG, "reopen ok")
        return true
    }

    fun describe(device: UsbDevice): String = buildString {
        append("${device.manufacturerName} / ${device.productName}\n")
        append("vid=0x%04X pid=0x%04X".format(device.vendorId, device.productId))
    }
}
