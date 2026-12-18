package dev.omadesk;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.util.ArrayList;
import java.util.List;

final class Sound {
    static final class Output {
        final int id;
        final String label;
        Output(int id, String label) { this.id = id; this.label = label; }
    }

    static String kind(AudioDeviceInfo d) {
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "Телефон";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST: return "Bluetooth";
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC: return "Монитор";
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_AUX_LINE: return "Провод";
            case AudioDeviceInfo.TYPE_DOCK:
            case AudioDeviceInfo.TYPE_DOCK_ANALOG: return "Док";
        }
        return null;
    }

    static List<Output> outputs(Context c) {
        List<Output> list = new ArrayList<>();
        list.add(new Output(0, "Авто"));
        AudioManager am = c.getSystemService(AudioManager.class);
        List<String> seen = new ArrayList<>();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            String k = kind(d);
            if (k == null) continue;
            String name = d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ? "Телефон" : k + ": " + d.getProductName();
            String key = d.getType() + "/" + d.getAddress() + "/" + name;
            if (seen.contains(key)) continue;
            seen.add(key);
            list.add(new Output(d.getId(), name));
        }
        return list;
    }

    static int current(Context c) {
        String address = Link.preferred();
        int type = Link.preferredType[0];
        if (address == null || type < 0) return 0;
        AudioManager am = c.getSystemService(AudioManager.class);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            if (d.getType() == type && address.equals(d.getAddress()) && kind(d) != null) return d.getId();
        return 0;
    }

    static String name(Context c, int id) {
        for (Output o : outputs(c)) if (o.id == id) return o.label;
        return "Авто";
    }
}
