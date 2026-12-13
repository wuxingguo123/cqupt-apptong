package cn.cqupt.apptong.sparevpn;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import hacker.silverwolf.punklorde.vpnengine.Vpnengine;

public final class CampusVpnActivity extends Activity {
    private static final int VPN_PERMISSION = 104;
    private final Runnable renderStatus = this::render;
    private TextView status;
    private EditText account;
    private EditText password;
    private EditText code;
    private Button connect;
    private Button verify;
    private Button disconnect;
    private Button done;
    private Button backButton;
    private boolean awaitingPermission;

    public static String connectionState() {
        return isAvailable() ? CampusVpnService.state().name() : "UNAVAILABLE";
    }

    public static boolean isAvailable() {
        try {
            Vpnengine.touch();
            return true;
        } catch (RuntimeException | LinkageError error) {
            return false;
        }
    }

    public static void open(Activity host) {
        host.runOnUiThread(() -> host.startActivity(new Intent(host, CampusVpnActivity.class)));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(0, 117, 103));
        ScrollView container = new ScrollView(this);
        container.setBackgroundColor(Color.WHITE);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(26), dp(22), dp(22));
        container.addView(form);
        setContentView(container);

        TextView title = addText(form, "内置校园 VPN", 23);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        addText(form, "https://" + CampusVpnService.GATEWAY, 14);
        addText(form, "仅为重邮 APP 通连接学校授权的校内资源。首次连接需允许 Android 建立 VPN。", 15);
        status = addText(form, "", 16);
        status.setTextColor(Color.rgb(0, 117, 103));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        account = addField(form, "学校统一认证账号", InputType.TYPE_CLASS_TEXT);
        password = addField(form, "学校统一认证密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code = addField(form, "验证码或动态口令", InputType.TYPE_CLASS_NUMBER);
        connect = addButton(form, "连接校园网", this::requestPermission);
        verify = addButton(form, "验证", this::verify);
        done = addButton(form, "返回应用", this::finish);
        disconnect = addButton(form, "断开连接", CampusVpnService::disconnect);
        backButton = addButton(form, "返回", this::finish);
        backButton.setBackgroundColor(Color.TRANSPARENT);
        backButton.setTextColor(Color.rgb(0, 117, 103));
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        CampusVpnService.observe(renderStatus);
    }

    @Override
    protected void onStop() {
        CampusVpnService.stopObserving(renderStatus);
        if (!awaitingPermission) password.getText().clear();
        code.getText().clear();
        super.onStop();
    }

    private void requestPermission() {
        if (account.getText().toString().trim().isEmpty()) {
            account.setError("请输入学校账号");
            return;
        }
        if (password.length() == 0) {
            password.setError("请输入密码");
            return;
        }
        try {
            Intent permission = VpnService.prepare(this);
            if (permission == null) {
                connect();
                return;
            }
            awaitingPermission = true;
            startActivityForResult(permission, VPN_PERMISSION);
        } catch (RuntimeException error) {
            awaitingPermission = false;
            password.getText().clear();
            status.setText("系统无法授权 VPN，请检查设备的 VPN 设置。");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != VPN_PERMISSION || !awaitingPermission) return;
        awaitingPermission = false;
        if (result == RESULT_OK) {
            connect();
        } else {
            password.getText().clear();
            status.setText("请允许系统建立 VPN 连接。");
        }
    }

    private void connect() {
        if (password.length() == 0) return;
        CampusVpnService.connect(this, account.getText().toString().trim(), password.getText().toString());
        password.getText().clear();
    }

    private void verify() {
        String value = code.getText().toString().trim();
        if (value.isEmpty()) {
            code.setError("请输入验证码或动态口令");
            return;
        }
        CampusVpnService.verify(value);
        code.getText().clear();
    }

    private void render() {
        CampusVpnService.State state = CampusVpnService.state();
        status.setText(CampusVpnService.detail());
        boolean idle = state == CampusVpnService.State.IDLE;
        boolean verifying = state == CampusVpnService.State.VERIFYING;
        boolean connected = state.connected();
        done.setVisibility(connected ? View.VISIBLE : View.GONE);
        backButton.setVisibility(connected ? View.GONE : View.VISIBLE);
        account.setVisibility(idle ? View.VISIBLE : View.GONE);
        password.setVisibility(idle ? View.VISIBLE : View.GONE);
        connect.setVisibility(idle ? View.VISIBLE : View.GONE);
        code.setVisibility(verifying ? View.VISIBLE : View.GONE);
        verify.setVisibility(verifying ? View.VISIBLE : View.GONE);
        disconnect.setVisibility(idle ? View.GONE : View.VISIBLE);
        disconnect.setEnabled(state != CampusVpnService.State.STOPPING);
        disconnect.setText(connected ? "断开连接" : "取消连接");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView addText(LinearLayout form, String text, int size) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(Color.rgb(24, 43, 35));
        label.setPadding(0, 0, 0, dp(12));
        form.addView(label);
        return label;
    }

    private EditText addField(LinearLayout form, String hint, int inputType) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(field);
        return field;
    }

    private Button addButton(LinearLayout form, String label, Runnable click) {
        Button button = new Button(this);
        button.setText(label);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(9));
        background.setColor(Color.rgb(0, 117, 103));
        button.setBackground(background);
        button.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        params.topMargin = dp(12);
        button.setLayoutParams(params);
        button.setOnClickListener(view -> click.run());
        form.addView(button);
        return button;
    }
}
