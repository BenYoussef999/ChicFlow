package com.chicflow.tunisia.network;

import com.chicflow.tunisia.sync.PhotoApi;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * The photo calls of the server over a plain HTTP connection (Volley is made for small JSON, not for files).
 * Plain Java (no Android classes). Blocks: call it from the sync thread only.
 * The login token is asked for at every call, so a new login is picked up.
 */
public class HttpPhotoApi implements PhotoApi {

    public interface TokenSource {
        String token();
    }

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;

    private final String baseUrl;               // ends with "/" (ApiConfig.BASE_URL)
    private final TokenSource tokens;

    public HttpPhotoApi(String baseUrl, TokenSource tokens) {
        this.baseUrl = baseUrl;
        this.tokens = tokens;
    }

    @Override
    public String upload(int remoteItemId, File file) throws ApiException {
        String boundary = "----ChicFlow" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection c = null;
        try {
            c = open("clothes/photo.php", "POST");
            c.setDoOutput(true);
            c.setChunkedStreamingMode(16 * 1024);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            try (OutputStream out = c.getOutputStream()) {
                write(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"id\"\r\n\r\n" + remoteItemId + "\r\n");
                write(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"photo.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n");
                try (InputStream in = new FileInputStream(file)) {
                    byte[] buffer = new byte[8192];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                }
                write(out, "\r\n--" + boundary + "--\r\n");
            }
            JSONObject data = readJson(c);
            String url = data.isNull("photo_url") ? "" : data.optString("photo_url", "");
            if (url.isEmpty()) throw new ApiException("The server did not confirm the photo.", 502);
            return url;
        } catch (IOException e) {
            throw new ApiException("No connection to the server.", -1);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override
    public void download(int remoteItemId, File dest) throws ApiException {
        HttpURLConnection c = null;
        File temp = new File(dest.getPath() + ".part");
        try {
            c = open("clothes/photo.php?id=" + remoteItemId, "GET");
            int status = c.getResponseCode();
            if (status != 200) {
                throw errorFrom(c, status);
            }
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            }
            if (!temp.renameTo(dest)) throw new IOException("Cannot save the photo.");
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw new ApiException("No connection to the server.", -1);
        } catch (ApiException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw e;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override
    public void delete(int remoteItemId) throws ApiException {
        HttpURLConnection c = null;
        try {
            c = open("clothes/photo_delete.php", "POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = c.getOutputStream()) {
                write(out, "{\"id\":" + remoteItemId + "}");
            }
            readJson(c);
        } catch (IOException e) {
            throw new ApiException("No connection to the server.", -1);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ------------------------------------------------------------------ helpers

    private HttpURLConnection open(String endpoint, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + endpoint).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        String token = tokens.token();
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/json, image/jpeg");
        return c;
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Reads {success, data} and returns "data", or throws the server's error message with its HTTP status. */
    private static JSONObject readJson(HttpURLConnection c) throws IOException, ApiException {
        int status = c.getResponseCode();
        String body = readAll(status >= 400 ? c.getErrorStream() : c.getInputStream());
        try {
            JSONObject root = new JSONObject(body);
            if (status < 400 && root.optBoolean("success", false)) {
                JSONObject data = root.optJSONObject("data");
                return data == null ? new JSONObject() : data;
            }
            throw new ApiException(root.optString("message", "Server error."), status < 400 ? 502 : status);
        } catch (JSONException e) {
            throw new ApiException("The server sent an answer the app cannot read.", status < 400 ? 502 : status);
        }
    }

    private static ApiException errorFrom(HttpURLConnection c, int status) throws IOException {
        String body = readAll(c.getErrorStream());
        try {
            return new ApiException(new JSONObject(body).optString("message", "Server error."), status);
        } catch (JSONException e) {
            return new ApiException("Server error.", status);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = stream.read(buffer)) > 0) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
