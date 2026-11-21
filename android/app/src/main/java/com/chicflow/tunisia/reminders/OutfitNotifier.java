package com.chicflow.tunisia.reminders;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.chicflow.tunisia.R;
import com.chicflow.tunisia.activities.SplashActivity;
import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.repository.WardrobeRepository;
import com.chicflow.tunisia.utils.WeekDays;

import java.util.ArrayList;
import java.util.List;

/** Builds and shows the "your outfit for tomorrow" notification. */
public final class OutfitNotifier {

    private static final String CHANNEL_ID = "outfit_reminders";
    private static final int NOTIFICATION_ID = 1001;

    private OutfitNotifier() { }

    /** True when the phone lets the app show notifications (Android 13+ asks the user, and the user can switch them off). */
    public static boolean canNotify(Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    public static void show(Context context, int day, Outfit outfit) {
        if (!canNotify(context)) return;
        createChannel(context);

        List<String> names = new ArrayList<>();
        for (int itemId : outfit.getItemIds()) {
            ClothingItem item = WardrobeRepository.getInstance().getById(itemId);
            if (item != null) names.add(item.getName());
        }
        StringBuilder joined = new StringBuilder();             // (String.join needs Android 8, the app supports 7)
        for (String name : names) {
            if (joined.length() > 0) joined.append(", ");
            joined.append(name);
        }
        String pieces = joined.toString();
        String text = pieces.isEmpty() ? outfit.getName() : outfit.getName() + " \u2014 " + pieces;

        Intent open = new Intent(context, SplashActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shirt)
                .setContentTitle(context.getString(R.string.reminder_title, WeekDays.name(day)))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(tap);
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build());
        } catch (SecurityException ignored) {
            // the permission was taken away a moment ago
        }
    }

    private static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(context.getString(R.string.reminder_channel_description));
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }
}
