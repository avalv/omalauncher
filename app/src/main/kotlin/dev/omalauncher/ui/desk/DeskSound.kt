package dev.omalauncher.ui.desk

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.annotation.WorkerThread
import dev.omalauncher.R
import dev.omalauncher.desk.shell.ShellLink

class DeskSound(
    private val context: Context,
    private val shell: ShellLink,
) {
    class Output(
        val id: Int,
        val label: String,
    )

    private val audio = context.getSystemService(AudioManager::class.java)

    private fun kind(d: AudioDeviceInfo): Int? =
        when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> R.string.desk_sound_phone
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST -> R.string.desk_sound_bluetooth
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> R.string.desk_sound_monitor
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.desk_sound_usb
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE -> R.string.desk_sound_wired
            AudioDeviceInfo.TYPE_DOCK, AudioDeviceInfo.TYPE_DOCK_ANALOG -> R.string.desk_sound_dock
            else -> null
        }

    fun outputs(): List<Output> {
        val list = arrayListOf(Output(0, context.getString(R.string.desk_sound_auto)))
        val seen = HashSet<String>()
        for (d in audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            val kind = kind(d) ?: continue
            val name = if (d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) context.getString(kind) else context.getString(kind) + ": " + d.productName
            if (seen.add("${d.type}/${d.address}/$name")) list += Output(d.id, name)
        }
        return list
    }

    @WorkerThread
    fun current(): Int {
        val preferred = shell.preferredAudio() ?: return 0
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == preferred.type && it.address == preferred.address && kind(it) != null }?.id ?: 0
    }

    fun name(id: Int) = outputs().firstOrNull { it.id == id }?.label ?: context.getString(R.string.desk_sound_auto)
}
