package com.chicflow.tunisia.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows a picture file in an ImageView without blocking the screen: decoded on a background thread at a
 * reduced size, kept in a small memory cache. A recycled list row never shows the picture of another row.
 */
public final class PhotoLoader {

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 1024 / 8)) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount() / 1024;
                }
            };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private PhotoLoader() { }

    /** @param targetPx the picture is decoded at about this size (its longest side) */
    public static void load(ImageView view, File file, int targetPx) {
        final String key = file.getAbsolutePath() + "|" + file.lastModified() + "|" + targetPx;
        view.setTag(key);

        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        POOL.execute(() -> {
            Bitmap bitmap = decode(file, targetPx);
            if (bitmap == null) return;
            CACHE.put(key, bitmap);
            MAIN.post(() -> {
                if (key.equals(view.getTag())) view.setImageBitmap(bitmap);      // still the same row?
            });
        });
    }

    /** Forget what is shown in this view (the row is reused for something without a photo). */
    public static void clear(ImageView view) {
        view.setTag(null);
        view.setImageDrawable(null);
    }

    private static Bitmap decode(File file, int targetPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0) return null;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }
}
