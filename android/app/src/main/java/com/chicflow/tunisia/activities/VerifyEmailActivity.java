package com.chicflow.tunisia.activities;

import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.chicflow.tunisia.R;
import com.chicflow.tunisia.network.ApiClient;
import com.chicflow.tunisia.network.ApiConfig;
import com.chicflow.tunisia.network.VerificationInfo;
import com.chicflow.tunisia.utils.OtpCode;
import com.chicflow.tunisia.utils.SessionManager;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Asks for the 6-digit code that was emailed to the user. Shown after registering, and after a login with an
 * email that was never confirmed. A right code logs the user in. "Resend code" waits for a countdown first.
 */
public class VerifyEmailActivity extends AppCompatActivity {

    public static final String EXTRA_EMAIL = "email";
    public static final String EXTRA_EMAIL_SENT = "email_sent";          // false = show the "could not send" notice
    public static final String EXTRA_RETRY_AFTER = "retry_after";        // seconds before "Resend code" works

    private TextInputLayout tilCode;
    private TextInputEditText etCode;
    private MaterialButton btnVerify, btnResend;
    private CircularProgressIndicator progress;
    private TextView tvError;

    private String email;
    private CountDownTimer timer;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_verify_email);

        email = getIntent().getStringExtra(EXTRA_EMAIL);
        if (email == null) {                       // should never happen: go back to the login screen
            finish();
            return;
        }

        tilCode = findViewById(R.id.tilCode);
        etCode = findViewById(R.id.etCode);
        btnVerify = findViewById(R.id.btnVerify);
        btnResend = findViewById(R.id.btnResend);
        progress = findViewById(R.id.progress);
        tvError = findViewById(R.id.tvError);

        ((TextView) findViewById(R.id.tvInfo)).setText(getString(R.string.verify_info, email));
        if (!getIntent().getBooleanExtra(EXTRA_EMAIL_SENT, true)) {
            showError(getString(R.string.verify_not_sent));
        }

        btnVerify.setOnClickListener(v -> attemptVerify());
        btnResend.setOnClickListener(v -> resend());
        etCode.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptVerify();
                return true;
            }
            return false;
        });
        findViewById(R.id.tvWrongEmail).setOnClickListener(v -> {
            startActivity(new Intent(this, RegisterActivity.class));
            finish();
        });

        startCountdown(getIntent().getIntExtra(EXTRA_RETRY_AFTER, VerificationInfo.DEFAULT_RETRY_SECONDS));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (timer != null) timer.cancel();
    }

    // ------------------------------------------------------------------ verify

    private void attemptVerify() {
        if (busy) return;
        tilCode.setError(null);
        tvError.setVisibility(View.GONE);

        String code = OtpCode.clean(String.valueOf(etCode.getText()));
        if (!OtpCode.isValid(code)) {
            tilCode.setError(getString(R.string.err_code));
            return;
        }

        JSONObject body = new JSONObject();
        try {
            body.put("email", email);
            body.put("code", code);
        } catch (JSONException e) {
            return;
        }

        setBusy(true);
        ApiClient.getInstance(this).post(ApiConfig.VERIFY_EMAIL, body, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                // Right code: the server verified the account and logged us in
                new SessionManager(VerifyEmailActivity.this).saveFromAuthResponse(data);
                Intent intent = new Intent(VerifyEmailActivity.this, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
            }

            @Override
            public void onError(String message, int httpStatus) {
                setBusy(false);
                showError(message);
                etCode.setText("");
            }
        });
    }

    // ------------------------------------------------------------------ resend

    private void resend() {
        if (busy) return;
        tvError.setVisibility(View.GONE);

        JSONObject body = new JSONObject();
        try {
            body.put("email", email);
        } catch (JSONException e) {
            return;
        }

        setBusy(true);
        btnResend.setEnabled(false);
        ApiClient.getInstance(this).post(ApiConfig.RESEND_OTP, body, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                setBusy(false);
                Toast.makeText(VerifyEmailActivity.this, R.string.verify_resent, Toast.LENGTH_SHORT).show();
                startCountdown(VerificationInfo.retryAfterFromResendJson(data));
            }

            @Override
            public void onError(String message, int httpStatus) {
                setBusy(false);
                showError(message);
                // "Please wait N seconds" or a mail problem: wait a little before the next try
                startCountdown(httpStatus == 429 ? 20 : 10);
            }
        });
    }

    /** "Resend code in 42 s" until the countdown ends, then the button works again. */
    private void startCountdown(int seconds) {
        if (timer != null) timer.cancel();
        btnResend.setEnabled(false);
        timer = new CountDownTimer(seconds * 1000L, 1000) {
            @Override
            public void onTick(long millisLeft) {
                btnResend.setText(getString(R.string.verify_resend_in, (int) Math.ceil(millisLeft / 1000.0)));
            }

            @Override
            public void onFinish() {
                btnResend.setText(R.string.btn_resend);
                btnResend.setEnabled(!busy);
            }
        }.start();
    }

    // ------------------------------------------------------------------ helpers

    private void setBusy(boolean value) {
        busy = value;
        progress.setVisibility(value ? View.VISIBLE : View.GONE);
        btnVerify.setEnabled(!value);
    }

    private void showError(String message) {
        tvError.setText(message);
        tvError.setVisibility(View.VISIBLE);
    }
}
