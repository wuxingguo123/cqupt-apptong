package cn.cqupt.apptong.vpn;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.sangfor.sdk.SFUemSDK;
import com.sangfor.sdk.base.SFAuthResultListener;
import com.sangfor.sdk.base.SFAuthType;
import com.sangfor.sdk.base.SFBaseMessage;
import com.sangfor.sdk.base.SFConstants;
import com.sangfor.sdk.base.SFLogoutListener;
import com.sangfor.sdk.base.SFLogoutType;
import com.sangfor.sdk.base.SFSDKFlags;
import com.sangfor.sdk.base.SFSDKMode;
import com.sangfor.sdk.base.SFTunnelStatus;
import com.sangfor.sdk.base.SFTunnelStatusListener;

import java.util.Collections;

final class CampusVpnSession implements SFAuthResultListener, SFTunnelStatusListener, SFLogoutListener {
    static final CampusVpnSession INSTANCE = new CampusVpnSession();
    static final String GATEWAY = "https://vpn.cqupt.edu.cn";

    enum State { UNAVAILABLE, IDLE, AUTHENTICATING, VERIFYING, CONNECTING, CONNECTED, DISCONNECTING, DISCONNECT_FAILED }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable connectionTimeout = () -> disconnect("连接超时，请重试。");
    private final Runnable logoutTimeout = () ->
            update(State.DISCONNECT_FAILED, "未收到断开确认，请重试。");
    private SFUemSDK sdk;
    private State state = State.UNAVAILABLE;
    private String status = "校园 VPN SDK 尚未初始化。";
    private String logoutStatus;
    private SFAuthType challenge;
    private String challengeKey;
    private Runnable observer;

    void initialize(Context context) {
        try {
            sdk = SFUemSDK.getInstance();
            int flags = SFSDKFlags.FLAGS_HOST_APPLICATION | SFSDKFlags.FLAGS_VPN_MODE_L3VPN;
            sdk.initSDK(context, SFSDKMode.MODE_VPN, flags, null);
            sdk.setAuthResultListener(this);
            sdk.getSFTunnel().registerTunnelStatusListener(this);
            sdk.registerLogoutListener(this);
            update(State.IDLE, "未连接");
        } catch (RuntimeException | LinkageError error) {
            update(State.UNAVAILABLE, "校园 VPN SDK 初始化失败，请检查安装包及设备架构。");
        }
    }

    State state() {
        return state;
    }

    String status() {
        return status;
    }

    void observe(Runnable callback) {
        observer = callback;
        callback.run();
    }

    void stopObserving(Runnable callback) {
        if (observer == callback) observer = null;
    }

    void connect(String username, String password) {
        if (state != State.IDLE) return;
        update(State.AUTHENTICATING, "正在验证校园账号…");
        main.postDelayed(connectionTimeout, 60_000);
        try {
            sdk.startPasswordAuth(GATEWAY, username, password);
        } catch (RuntimeException error) {
            disconnect("无法启动校园账号认证。");
        }
    }

    void verify(String response) {
        if (state != State.VERIFYING) return;
        update(State.AUTHENTICATING, "正在验证验证码…");
        main.postDelayed(connectionTimeout, 60_000);
        try {
            sdk.doSecondaryAuth(challenge, Collections.singletonMap(challengeKey, response));
        } catch (RuntimeException error) {
            disconnect("无法提交验证码。");
        }
    }

    void disconnect() {
        disconnect("未连接");
    }

    private void disconnect(String afterLogout) {
        if (state == State.IDLE || state == State.UNAVAILABLE || state == State.DISCONNECTING) return;
        main.removeCallbacks(connectionTimeout);
        logoutStatus = afterLogout;
        update(State.DISCONNECTING, "正在断开…");
        main.postDelayed(logoutTimeout, 15_000);
        try {
            sdk.logout();
        } catch (RuntimeException error) {
            main.removeCallbacks(logoutTimeout);
            update(State.DISCONNECT_FAILED, "断开请求失败，请重试。");
        }
    }

    @Override
    public void onAuthSuccess(SFBaseMessage message) {
        main.post(() -> {
            if (state != State.AUTHENTICATING) return;
            update(State.CONNECTING, "正在建立 VPN 隧道…");
            try {
                sdk.getSFTunnel().startTunnel();
            } catch (RuntimeException error) {
                disconnect("无法启动 VPN 隧道。");
            }
        });
    }

    @Override
    public void onAuthFailed(SFBaseMessage message) {
        main.post(() -> {
            if (state != State.AUTHENTICATING && state != State.VERIFYING) return;
            main.removeCallbacks(connectionTimeout);
            update(State.IDLE, errorMessage("校园账号认证失败", message));
        });
    }

    @Override
    public void onAuthProgress(SFAuthType type, SFBaseMessage message) {
        main.post(() -> {
            if (state != State.AUTHENTICATING) return;
            main.removeCallbacks(connectionTimeout);
            challenge = type;
            switch (type) {
                case AUTH_TYPE_SMS:
                    challengeKey = SFConstants.AUTH_KEY_SMS;
                    update(State.VERIFYING, "请输入短信验证码。");
                    break;
                case AUTH_TYPE_TOKEN:
                case AUTH_TYPE_TOKEN_TOTP:
                case AUTH_TYPE_TOKEN_HTTPS:
                case AUTH_TYPE_TOKEN_RADIUS:
                    challengeKey = SFConstants.AUTH_KEY_TOKEN;
                    update(State.VERIFYING, "请输入动态令牌。");
                    break;
                default:
                    disconnect("学校要求额外认证，当前版本暂不支持此方式。");
            }
        });
    }

    @Override
    public void onTunnelStarted(SFBaseMessage message) {
        main.post(() -> {
            if (state != State.CONNECTING) return;
            main.removeCallbacks(connectionTimeout);
            if (message != null && message.mErrCode == 0) {
                update(State.CONNECTED, "校园 VPN 已连接");
            } else {
                disconnect(errorMessage("VPN 隧道启动失败", message));
            }
        });
    }

    @Override
    public void onTunnelStoped() {
        main.post(this::handleTunnelOffline);
    }

    @Override
    public void onTunnelStatusChanged(SFTunnelStatus tunnelStatus) {
        if (tunnelStatus == SFTunnelStatus.OFFLINE) main.post(this::handleTunnelOffline);
    }

    private void handleTunnelOffline() {
        if (state == State.CONNECTED) disconnect("校园 VPN 已断开。");
    }

    @Override
    public void onLogout(SFLogoutType type, SFBaseMessage message) {
        main.post(() -> {
            if (state == State.IDLE || state == State.UNAVAILABLE) return;
            main.removeCallbacks(connectionTimeout);
            main.removeCallbacks(logoutTimeout);
            if (state == State.DISCONNECTING || state == State.DISCONNECT_FAILED) {
                if (message != null && message.mErrCode != 0) {
                    update(State.DISCONNECT_FAILED, errorMessage("断开失败", message));
                    return;
                }
                update(State.IDLE, logoutStatus);
                return;
            }
            update(State.IDLE, "校园 VPN 会话已结束。");
        });
    }

    private void update(State next, String message) {
        state = next;
        status = message;
        if (observer != null) observer.run();
    }

    private String errorMessage(String fallback, SFBaseMessage message) {
        if (message == null) return fallback;
        return fallback + "（" + message.mErrCode + "）";
    }
}
