package com.managetransportation.driver;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "RideAlert")
public class RideAlert extends Plugin {
    private static final String FALLBACK = "ride_offers";
    private static final AudioAttributes ATTRIBUTES = new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    private Ringtone tone;

    private static Uri sound(Context context, String name) {
        return Uri.parse("android.resource://" + context.getPackageName() + "/raw/" + name);
    }

    static void prepare(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel old = manager.getNotificationChannel("rides");
        // Android retains the sound across upgrades. Only retire the missing resource
        // from v1.1. Preserve user-selected tones, muted channels and blocked alerts.
        if (old != null && (!sound(context,"default").equals(old.getSound())
                || old.getImportance() < NotificationManager.IMPORTANCE_DEFAULT)) return;
        NotificationChannel channel = new NotificationChannel(FALLBACK,
            context.getString(R.string.ride_alerts), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(sound(context,"ride_offer"), ATTRIBUTES);
        manager.createNotificationChannel(channel);
        // Firebase uses the manifest default when the sender's old channel is absent.
        if (old != null) manager.deleteNotificationChannel("rides");
    }

    @PluginMethod public void play(PluginCall call) {
        Context context = getContext();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL
                || audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) == 0
                || manager.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL) {
            call.reject("Muted");
            return;
        }
        Uri uri = sound(context,"ride_offer");
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = manager.getNotificationChannel("rides");
            if (channel == null) channel = manager.getNotificationChannel(FALLBACK);
            if (channel == null || channel.getImportance() < NotificationManager.IMPORTANCE_DEFAULT
                    || channel.getSound() == null) {
                call.reject("Channel muted");
                return;
            }
            uri = channel.getSound();
        }
        try {
            if (tone != null) tone.stop();
            tone = RingtoneManager.getRingtone(context, uri);
            if (tone == null) { call.reject("Missing sound"); return; }
            tone.setAudioAttributes(ATTRIBUTES);
            tone.play();
            call.resolve();
        } catch (RuntimeException e) { call.reject("Audio unavailable"); }
    }

    @Override protected void handleOnDestroy() {
        if (tone != null) tone.stop();
    }
}
