package cn.cqupt.apptong.sparevpn;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

// Native test host for ARM64 emulators that cannot start the uni-app JS process.
public final class SportsPreviewActivity extends Activity {
    private static final String PORTAL = "https://vpn.cqupt.edu.cn/portal/#!/service";
    private static final String SPORTS = "http://172.20.2.228/sunlight/";
    private LinearLayout page;
    private TextView status;
    private Button manage;
    private WebView browser;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(0, 117, 103));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.WHITE);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("智慧体育 · 连接测试");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title);
        status = new TextView(this);
        status.setPadding(0, pad, 0, pad);
        status.setTextSize(16);
        page.addView(status);
        manage = button("连接内置 VPN", () -> CampusVpnActivity.open(this));
        button("打开智慧体育网页版", () -> openWeb(SPORTS));
        button("打开校园 VPN 网页门户", () -> openWeb(PORTAL));
        setContentView(page);
    }

    @Override
    protected void onResume() {
        super.onResume();
        String state = CampusVpnActivity.connectionState();
        manage.setEnabled(!"UNAVAILABLE".equals(state));
        manage.setText("IDLE".equals(state) ? "连接内置 VPN" : "管理内置 VPN");
        if ("UNAVAILABLE".equals(state)) status.setText("当前环境无法加载 ARM64 连接模块。");
        else if ("IDLE".equals(state)) status.setText("校外请先连接内置 VPN，再打开智慧体育网页版。");
        else status.setText(CampusVpnService.detail());
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(Color.rgb(0, 105, 92));
        button.setOnClickListener(view -> action.run());
        page.addView(button);
        return button;
    }

    private void openWeb(String url) {
        browser = new WebView(this);
        browser.getSettings().setJavaScriptEnabled(true);
        browser.getSettings().setDomStorageEnabled(true);
        browser.getSettings().setAllowFileAccess(false);
        browser.getSettings().setAllowContentAccess(false);
        browser.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                return !"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (view != browser || !request.isForMainFrame()) return;
                view.post(() -> {
                    if (view != browser) return;
                    closeWeb();
                    status.setText("网页连接失败，请检查网络和内置 VPN 状态。");
                });
            }
        });
        setContentView(browser);
        browser.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (browser != null) closeWeb();
        else super.onBackPressed();
    }

    private void closeWeb() {
        WebView old = browser;
        browser = null;
        setContentView(page);
        old.destroy();
    }

    @Override
    protected void onDestroy() {
        if (browser != null) closeWeb();
        super.onDestroy();
    }
}
