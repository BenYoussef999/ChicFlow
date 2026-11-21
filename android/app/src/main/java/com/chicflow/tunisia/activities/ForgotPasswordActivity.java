package com.chicflow.tunisia.activities;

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
import com.chicflow.tunisia.utils.Validators;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * "Forgot password", in two steps on one screen:
 *  1. the user types the account email -> auth/forgot_password.php emails a 6-digit code;
 *  2. the user types the code and a new password -> auth/reset_password.php changes it.
 * The server answers step 1 the same way for every email, so this screen never says whether the email is
 * registered. After a reset the user goes back to the login screen (no automatic login).
 */
public class ForgotPasswordActivity extends AppCompatActivity {

    public static final String EXTRA_EMAIL = "email";                 // optional: already typed on the login screen
    private static final String STATE_CODE_STEP = "code_step";
    private static final String STATE_EMAIL = "email";

    private View groupEmail, groupCode, tvOtherEmail;
    private TextInputLayout tilEmail, tilCode, tilNewPassword, tilConfirm;
    private TextInputEditText etEmail, etCode, etNewPassword, etConfirm;
    private MaterialButton btnSend, btnReset, btnResend;
    private CircularProgressIndicator progress;
    private TextView tvInfo, tvError;

    private String email = "";
    private boolean codeStep = false;
    private boolean busy = false;
    private CountDownTimer timer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_forgot_password);

        groupEmail = findViewById(R.id.groupEmail);
        groupCode = findViewById(R.id.groupCode);
        tvOtherEmail = findViewById(R.id.tvOtherEmail);
        tilEmail = findViewById(R.id.tilEmail);
        tilCode = findViewById(R.id.tilCode);
        tilNewPassword = findViewById(R.id.tilNewPassword);
        tilConfirm = findViewById(R.id.tilConfirm);
        etEmail = findViewById(R.id.etEmail);
        etCode = findViewById(R.id.etCode);
        etNewPassword = findViewById(R.id.etNewPassword);
        etConfirm = findViewById(R.id.etConfirm);
        btnSend = findViewById(R.id.btnSend);
        btnReset = findViewById(R.id.btnReset);
        btnResend = findViewById(R.id.btnResend);
        progress = findViewById(R.id.progress);
        tvInfo = findViewById(R.id.tvInfo);
        tvError = findViewById(R.id.tvError);

        btnSend.setOnClickListener(v -> requestCode(false));
        btnResend.setOnClickListener(v -> requestCode(true));
        btnReset.setOnClickListener(v -> attemptReset());
        tvOtherEmail.setOnClickListener(v -> showEmailStep());
        etEmail.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                requestCode(false);
                return true;
            }
            return false;
        });
        etConfirm.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptReset();
                return true;
            }
            return false;
        });

        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_CODE_STEP, false)) {
            email = savedInstanceState.getString(STATE_EMAIL, "");
            showCodeStep(0);                               // a code was already requested: no new countdown after a rotation
        } else {
            String given = getIntent().getStringExtra(EXTRA_EMAIL);
            if (given != null) etEmail.setText(given);
            showEmailStep();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_CODE_STEP, codeStep);
        outState.putString(STATE_EMAIL, email);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (timer != null) timer.cancel();
    }

    // ------------------------------------------------------------------ steps

    private void showEmailStep() {
        codeStep = false;
        if (timer != null) timer.cancel();
        groupEmail.setVisibility(View.VISIBLE);
        groupCode.setVisibility(View.GONE);
        tvOtherEmail.setVisibility(View.GONE);
        tvInfo.setText(R.string.forgot_info_email);
        clearErrors();
    }

    private void showCodeStep(int countdownSeconds) {
        codeStep = true;
        groupEmail.setVisibility(View.GONE);
        groupCode.setVisibility(View.VISIBLE);
        tvOtherEmail.setVisibility(View.VISIBLE);
        tvInfo.setText(getString(R.string.forgot_info_code, email));
        clearErrors();
        etCode.setText("");
        etNewPassword.setText("");
        etConfirm.setText("");
        if (countdownSeconds > 0) {
            startCountdown(countdownSeconds);
        } else {
            btnResend.setText(R.string.btn_resend);
            btnResend.setEnabled(!busy);
        }
    }

    // ------------------------------------------------------------------ step 1: ask for a code

    /** @param resend true when the user taps "Resend code" (the email is already known) */
    private void requestCode(boolean resend) {
        if (busy) return;
        clearErrors();

        String typed = resend ? email : String.valueOf(etEmail.getText()).trim();
        if (!Validators.isValidEmail(typed)) {
            tilEmail.setError(getString(R.string.err_email));
            return;
        }

        JSONObject body = new JSONObject();
        try {
            body.put("email", typed);
        } catch (JSONException e) {
            return;
        }

        final String sentTo = typed;
        setBusy(true);
        if (resend) btnResend.setEnabled(false);
        ApiClient.getInstance(this).post(ApiConfig.FORGOT_PASSWORD, body, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                setBusy(false);
                email = sentTo;
                int wait = VerificationInfo.retryAfterFromResendJson(data);
                if (resend) {
                    Toast.makeText(ForgotPasswordActivity.this, R.string.verify_resent, Toast.LENGTH_SHORT).show();
                    startCountdown(wait);
                } else {
                    showCodeStep(wait);
                }
            }

            @Override
            public void onError(String message, int httpStatus) {
                setBusy(false);
                showError(message);
                if (resend) startCountdown(httpStatus == 429 ? 20 : 10);
            }
        });
    }

    // ------------------------------------------------------------------ step 2: code + new password

    private void attemptReset() {
        if (busy) return;
        clearErrors();

        String code = OtpCode.clean(String.valueOf(etCode.getText()));
        String password = String.valueOf(etNewPassword.getText());
        String confirm = String.valueOf(etConfirm.getText());

        boolean valid = true;
        if (!OtpCode.isValid(code)) {
            tilCode.setError(getString(R.string.err_code));
            valid = false;
        }
        if (!Validators.isValidPassword(password)) {
            tilNewPassword.setError(getString(R.string.err_password));
            valid = false;
        } else if (!password.equals(confirm)) {
            tilConfirm.setError(getString(R.string.err_password_match));
            valid = false;
        }
        if (!valid) return;

        JSONObject body = new JSONObject();
        try {
            body.put("email", email);
            body.put("code", code);
            body.put("new_password", password);
        } catch (JSONException e) {
            return;
        }

        setBusy(true);
        ApiClient.getInstance(this).post(ApiConfig.RESET_PASSWORD, body, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                Toast.makeText(ForgotPasswordActivity.this, R.string.forgot_done, Toast.LENGTH_LONG).show();
                finish();                                   // back to the login screen below this one
            }

            @Override
            public void onError(String message, int httpStatus) {
                setBusy(false);
                showError(message);
                etCode.setText("");
            }
        });
    }

    // ------------------------------------------------------------------ helpers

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

    private void setBusy(boolean value) {
        busy = value;
        progress.setVisibility(value ? View.VISIBLE : View.GONE);
        btnSend.setEnabled(!value);
        btnReset.setEnabled(!value);
    }

    private void clearErrors() {
        tilEmail.setError(null);
        tilCode.setError(null);
        tilNewPassword.setError(null);
        tilConfirm.setError(null);
        tvError.setVisibility(View.GONE);
    }

    private void showError(String message) {
        tvError.setText(message);
        tvError.setVisibility(View.VISIBLE);
    }
}
