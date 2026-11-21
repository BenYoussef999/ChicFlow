package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.network.AiProblem;
import com.chicflow.tunisia.network.AiSuggestion;
import com.chicflow.tunisia.network.ApiClient;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Asks the server's AI endpoint for an outfit. The phone never talks to the AI service itself:
 * the secret API key stays on the server, which also checks the answer before sending it.
 *
 * The AI needs a connection. Whatever goes wrong (offline, server busy, unusable answer) the screen
 * is told with onUnavailable(problem, serverMessage) and falls back to its own rule-based suggestion,
 * saying why.
 */
public class AiRepository {

    public interface Callback {
        void onSuggestion(AiSuggestion suggestion);

        /** @param serverMessage the server's own sentence (used for BUSY: "you used your suggestions..."), may be empty */
        void onUnavailable(AiProblem problem, String serverMessage);
    }

    /** The server waits up to 20 s for the AI, so the phone waits a little longer. */
    private static final int TIMEOUT_MS = 30000;

    private final ApiClient api;

    public AiRepository(Context context) {
        this.api = ApiClient.getInstance(context);
    }

    public void suggest(String occasion, Callback callback) {
        JSONObject body = new JSONObject();
        try {
            body.put("occasion", occasion);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }

        api.post("ai/suggest.php", body, TIMEOUT_MS, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                AiSuggestion suggestion = AiSuggestion.fromJson(data);
                if (suggestion != null) {
                    callback.onSuggestion(suggestion);
                } else {
                    callback.onUnavailable(AiProblem.BAD_ANSWER, "");
                }
            }

            @Override
            public void onError(String message, int httpStatus) {
                callback.onUnavailable(AiProblem.fromHttpStatus(httpStatus), message == null ? "" : message);
            }
        });
    }
}
