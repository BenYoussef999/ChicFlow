package com.chicflow.tunisia.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Turns a picture from the camera or the gallery into a small, upright JPEG (at most 1024 px, quality 85):
 * quick to upload and cheap to store. The camera's rotation (EXIF) is applied to the pixels, so the picture
 * looks right everywhere and the server (which strips metadata) needs no rotation. Call from a background thread.
 */
public final class PhotoFiles {

    public static final int MAX_SIDE = 1024;
    private static final int QUALITY = 85;

    private PhotoFiles() { }

    public static void processToJpeg(Context context, Uri source, File dest) throws IOException {
        // 1. size of the picture, without loading it
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(context, source)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("This file is not a picture.");

        // 2. load it, at a reduced size when it is very large
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE * 2);
        Bitmap decoded;
        try (InputStream in = open(context, source)) {
            decoded = BitmapFactory.decodeStream(in, null, opts);
        } catch (OutOfMemoryError e) {
            throw new IOException("The picture is too large.");
        }
        if (decoded == null) throw new IOException("This picture could not be read.");

        // 3. rotation written by the camera
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = open(context, source)) {
            orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            // no metadata (some gallery pictures): keep the picture as it is
        }

        Matrix matrix = matrixFor(orientation);
        float scale = Math.min(1f, (float) MAX_SIDE / Math.max(decoded.getWidth(), decoded.getHeight()));
        if (scale < 1f) matrix.postScale(scale, scale);

        Bitmap result = decoded;
        try {
            if (!matrix.isIdentity()) {
                result = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
            }
            try (OutputStream out = new FileOutputStream(dest)) {
                if (!result.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) throw new IOException("The picture could not be saved.");
            }
        } catch (OutOfMemoryError e) {
            throw new IOException("The picture is too large.");
        } finally {
            if (result != decoded) result.recycle();
            decoded.recycle();
        }
    }

    /** The power of 2 that brings the longest side down to about "target" pixels (1 = no reduction). */
    static int sampleSize(int width, int height, int target) {
        int sample = 1;
        while (Math.max(width, height) / (sample * 2) >= target) sample *= 2;
        return sample;
    }

    private static Matrix matrixFor(int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.postRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.postRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.postRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.postScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                m.postRotate(90);
                m.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                m.postRotate(270);
                m.postScale(-1, 1);
                break;
            default:
                break;
        }
        return m;
    }

    private static InputStream open(Context context, Uri uri) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Cannot open the picture.");
        return in;
    }
}
