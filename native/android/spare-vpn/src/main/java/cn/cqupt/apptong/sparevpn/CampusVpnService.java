package cn.cqupt.apptong.sparevpn;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import hacker.silverwolf.punklorde.vpnengine.GatewayTunnel;
import hacker.silverwolf.punklorde.vpnengine.IPv4Relay;
import hacker.silverwolf.punklorde.vpnengine.NetworkResources;
import hacker.silverwolf.punklorde.vpnengine.Session;
import hacker.silverwolf.punklorde.vpnengine.Vpnengine;

public final class CampusVpnService extends VpnService {
    static final String GATEWAY = "vpn.cqupt.edu.cn:443";
    enum State {
        IDLE, CONNECTING, VERIFYING, CONNECTED, NO_SPORTS_ROUTE, STOPPING;

        boolean connected() {
            return this == CONNECTED || this == NO_SPORTS_ROUTE;
        }
    }

    private static final int MTU = 1500;
    private static final int NOTIFICATION_ID = 302;
    private static final String CHANNEL = "campus-vpn";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Connection current;
    private static volatile State state = State.IDLE;
    private static String detail = "未连接";
    private static Runnable observer;
    private Connection running;

    static State state() { return state; }
    static String detail() { return detail; }

    static void observe(Runnable listener) {
        observer = listener;
        listener.run();
    }

    static void stopObserving(Runnable listener) {
        if (observer == listener) observer = null;
    }

    static void connect(Activity activity, String account, String password) {
        if (current != null) return;
        current = new Connection(account, password);
        display(State.CONNECTING, "正在验证校园账号…");
        Intent intent = new Intent(activity, CampusVpnService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) activity.startForegroundService(intent);
            else activity.startService(intent);
        } catch (RuntimeException error) {
            current = null;
            display(State.IDLE, "无法启动校园 VPN 服务。");
        }
    }

    static void verify(String code) {
        if (current == null || state != State.VERIFYING) return;
        display(State.CONNECTING, "正在验证…");
        current.codes.offer(code);
    }

    static void disconnect() {
        if (current == null || current.cancelled) return;
        display(State.STOPPING, "正在断开…");
        current.cancel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running != null) return START_NOT_STICKY;
        Connection connection = current;
        if (connection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        running = connection;
        try {
            startForeground(NOTIFICATION_ID, notification());
        } catch (RuntimeException error) {
            finish(connection, "无法启动校园 VPN 前台服务。");
            return START_NOT_STICKY;
        }
        connection.worker = new Thread(() -> runTunnel(connection), "campus-vpn");
        connection.worker.start();
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        MAIN.post(() -> {
            if (running != null && running == current) disconnect();
        });
    }

    @Override
    public void onDestroy() {
        if (running != null && running == current) disconnect();
        super.onDestroy();
    }

    private void runTunnel(Connection connection) {
        String result = "校园 VPN 已断开。";
        try {
            connection.checkCancelled();
            Session session = Vpnengine.newProtectedSession(GATEWAY, fd -> protect((int) fd));
            connection.session.set(session);
            connection.checkCancelled();
            String phase = session.authenticate(connection.account, connection.takePassword());
            while (phase.equals("waiting_sms") || phase.equals("waiting_totp")) {
                connection.checkCancelled();
                publish(connection, State.VERIFYING, phase.equals("waiting_sms") ? "请输入短信验证码。" : "请输入动态口令。");
                String code = connection.codes.poll(2, TimeUnit.MINUTES);
                connection.checkCancelled();
                if (code == null) throw new IOException("Authentication timed out");
                phase = session.submitCode(code);
            }
            if (!phase.equals("authenticated")) throw new IOException("Authentication did not complete");
            connection.checkCancelled();
            publish(connection, State.CONNECTING, "正在建立 VPN 隧道…");

            GatewayTunnel tunnel = session.openTunnel(MTU);
            connection.tunnel.set(tunnel);
            connection.checkCancelled();
            IPv4Relay relay = tunnel.relay();
            if (relay == null) throw new IOException("No VPN packet relay");
            ParcelFileDescriptor device = establish(tunnel, connection);
            connection.device.set(device);
            connection.checkCancelled();
            if (connection.routesSports) {
                publish(connection, State.CONNECTED, "校园 VPN 已连接");
            } else {
                publish(connection, State.NO_SPORTS_ROUTE, "VPN 已连接，但学校下发的网段未覆盖智慧体育。请连接校园网，或联系学校信息化办确认访问权限。");
            }
            relay.relayAndroidTun(device.getFd());
        } catch (Exception | LinkageError error) {
            result = "校园 VPN 连接失败，请检查账号、验证码或网络后重试。";
        } finally {
            connection.password = null;
            connection.release();
            String finalDetail = result;
            MAIN.post(() -> finish(connection, connection.cancelled ? "未连接" : finalDetail));
        }
    }

    private ParcelFileDescriptor establish(GatewayTunnel tunnel, Connection connection) throws IOException {
        NetworkResources resources = tunnel.resources();
        if (resources == null) throw new IOException("No campus network configuration");
        Builder builder = new Builder().setSession("重邮校园 VPN").setMtu(MTU)
                .addAddress(ipv4(tunnel.assignedAddress()), 32);
        try {
            builder.addAllowedApplication(getPackageName());
        } catch (android.content.pm.PackageManager.NameNotFoundException error) {
            throw new IOException("Cannot route campus resources for this app", error);
        }
        String routes = resources.routeAddresses();
        if (routes == null || routes.trim().isEmpty()) throw new IOException("No campus routes");
        for (String address : routes.split(",")) {
            String[] route = address.trim().split("/", -1);
            int prefix = route.length == 2 ? Integer.parseInt(route[1]) : 32;
            if (route.length > 2 || prefix <= 0 || prefix > 32) throw new IOException("Invalid campus route");
            InetAddress network = ipv4(route[0]);
            builder.addRoute(network, prefix);
            connection.routesSports |= SportsRoute.matches(network, prefix);
        }
        String dns = tunnel.dnsProxyAddress();
        if (dns == null || dns.trim().isEmpty()) dns = resources.dnsServers();
        if (dns != null && !dns.trim().isEmpty()) {
            for (String address : dns.split(",")) {
                InetAddress server = ipv4(address.trim());
                builder.addDnsServer(server).addRoute(server, 32);
            }
        }
        ParcelFileDescriptor device = builder.establish();
        if (device == null) throw new IOException("VPN permission is unavailable");
        return device;
    }

    private static InetAddress ipv4(String address) throws IOException {
        if (!address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw new IOException("Invalid IPv4 address");
        String[] parts = address.split("\\.");
        byte[] bytes = new byte[4];
        for (int index = 0; index < bytes.length; index++) {
            int part = Integer.parseInt(parts[index]);
            if (part > 255) throw new IOException("Invalid IPv4 address");
            bytes[index] = (byte) part;
        }
        InetAddress parsed = InetAddress.getByAddress(bytes);
        if (parsed.isAnyLocalAddress() || parsed.isLoopbackAddress() || parsed.isMulticastAddress()) {
            throw new IOException("Invalid campus network address");
        }
        return parsed;
    }

    private void finish(Connection connection, String result) {
        running = null;
        if (current != connection) return;
        current = null;
        display(State.IDLE, result);
        stopForeground(true);
        stopSelf();
    }

    private static void publish(Connection connection, State next, String message) {
        MAIN.post(() -> {
            if (current == connection && !connection.cancelled) display(next, message);
        });
    }

    private static void display(State next, String message) {
        state = next;
        detail = message;
        if (observer != null) observer.run();
    }

    private Notification notification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "校园 VPN", NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        Intent activity = new Intent(this, CampusVpnActivity.class);
        PendingIntent open = PendingIntent.getActivity(this, 0, activity, PendingIntent.FLAG_IMMUTABLE);
        return builder.setContentTitle("校园 VPN").setContentText("点此查看连接状态")
                .setContentIntent(open).setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true).build();
    }

    private static final class Connection {
        final String account;
        final ArrayBlockingQueue<String> codes = new ArrayBlockingQueue<>(1);
        final AtomicReference<Session> session = new AtomicReference<>();
        final AtomicReference<GatewayTunnel> tunnel = new AtomicReference<>();
        final AtomicReference<ParcelFileDescriptor> device = new AtomicReference<>();
        volatile String password;
        volatile boolean cancelled;
        boolean routesSports;
        Thread worker;

        Connection(String account, String password) {
            this.account = account;
            this.password = password;
        }

        String takePassword() {
            String value = password;
            password = null;
            return value;
        }

        void checkCancelled() throws InterruptedException {
            if (cancelled) throw new InterruptedException();
        }

        void cancel() {
            cancelled = true;
            if (worker != null) worker.interrupt();
            new Thread(this::release, "campus-vpn-disconnect").start();
        }

        synchronized void release() {
            ParcelFileDescriptor oldDevice = device.getAndSet(null);
            GatewayTunnel oldTunnel = tunnel.getAndSet(null);
            Session oldSession = session.getAndSet(null);
            if (oldDevice != null) close(oldDevice);
            if (oldTunnel != null) close(oldTunnel::close);
            if (oldSession != null) close(oldSession::close);
        }

        private static void close(AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception | LinkageError ignored) {
                // Release the other handles even if one already closed.
            }
        }
    }
}
