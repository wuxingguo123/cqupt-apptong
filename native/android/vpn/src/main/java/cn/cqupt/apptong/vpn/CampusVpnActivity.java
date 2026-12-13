package cn.cqupt.apptong.vpn;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class CampusVpnActivity extends Activity {
    private final CampusVpnSession session = CampusVpnSession.INSTANCE;
    private final Runnable refresh = this::render;
    private LinearLayout form;
    private TextView status;
    private EditText code;
    private Button connect;
    private Button disconnect;

    public static int accountSettingsVersion() {
        return 1;
    }

    public static void openWithSavedAccount(Activity host, String username, String password) {
        host.runOnUiThread(() -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            host.startActivity(new Intent(host, CampusVpnActivity.class));
            if (!username.isEmpty() && !password.isEmpty()) {
                CampusVpnSession.INSTANCE.connect(username, password);
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(24);
        form.setPadding(padding, padding, padding, padding);
        scroll.addView(form);
        setContentView(scroll);

        TextView gateway = new TextView(this);
        gateway.setText(CampusVpnSession.GATEWAY);
        form.addView(gateway);
        status = new TextView(this);
        status.setTextSize(16);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addControl(status);

        code = addField("验证码或动态令牌", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);

        connect = new Button(this);
        connect.setText("验证");
        connect.setOnClickListener(view -> verify());
        addControl(connect);

        disconnect = new Button(this);
        disconnect.setOnClickListener(view -> session.disconnect());
        addControl(disconnect);
    }

    @Override
    protected void onStart() {
        super.onStart();
        session.observe(refresh);
    }

    @Override
    protected void onStop() {
        session.stopObserving(refresh);
        code.getText().clear();
        super.onStop();
    }

    private void verify() {
        if (session.state() != CampusVpnSession.State.VERIFYING) return;
        String response = code.getText().toString().trim();
        if (response.isEmpty()) {
            code.setError("请输入验证码或动态令牌");
            return;
        }
        hideKeyboard(code);
        code.getText().clear();
        session.verify(response);
    }

    private void render() {
        CampusVpnSession.State current = session.state();
        boolean idle = current == CampusVpnSession.State.IDLE;
        boolean verifying = current == CampusVpnSession.State.VERIFYING;
        boolean canCancel = current == CampusVpnSession.State.AUTHENTICATING
                || current == CampusVpnSession.State.CONNECTING || verifying;
        status.setText(idle ? session.status() + "\n返回校园 VPN 可再次连接。在个人页修改账号密码。" : session.status());
        code.setVisibility(verifying ? View.VISIBLE : View.GONE);
        connect.setVisibility(verifying ? View.VISIBLE : View.GONE);
        disconnect.setVisibility(canCancel || current == CampusVpnSession.State.CONNECTED
                || current == CampusVpnSession.State.DISCONNECT_FAILED ? View.VISIBLE : View.GONE);
        disconnect.setText(canCancel ? "取消连接" : "断开连接");
    }

    private EditText addField(String hint, int inputType) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setSaveEnabled(false);
        addControl(field);
        return field;
    }

    private void addControl(View view) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        layout.topMargin = dp(12);
        form.addView(view, layout);
    }

    private void hideKeyboard(View view) {
        InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
