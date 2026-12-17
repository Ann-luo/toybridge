package com.dsh.toybridge;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 艾娃（SVAKOM Elva）原生 BLE 桥：
 * - FFE0 / FFE1
 * - 手动强度（55 04）：55 04 00 00 01 <0-255> AA；停止 55 04 00 00 00 00 AA
 * - 模式/档位（55 03）：55 03 00 00 <mode 1-6> <level 1-5> 00
 *   mode 1-5=5 种花样，mode 6=智能模式（2026-12-17 探针实测有反应、节奏有变化）
 * - 每 1.4s 续命；单次连续最长 10 分钟；30s 无新指令自动停；断开自动停
 * - 上限默认 100%，仅可在 App 界面改（不走 HTTP）；档位按 30/45/65/80/100% 受上限约束
 * - 本地 HTTP 127.0.0.1:8896（都要 token）：
 *   /status
 *   /set?level=0-100
 *   /mode?mode=1-6&level=1-5
 *   /stop
 */
public class ToyService extends Service {
    private static final String TAG = "ToyBridge";
    public static final int PORT = 8896;
    public static final String TOKEN = "dsh-toy-2026";
    public static final String ACTION_CONNECT = "com.dsh.toybridge.CONNECT";
    public static final String ACTION_STOP = "com.dsh.toybridge.STOP";
    public static final String ACTION_SET_CAP = "com.dsh.toybridge.SET_CAP";
    public static final String EXTRA_ADDRESS = "address";
    public static final String EXTRA_CAP = "cap";

    private static final UUID SERVICE_UUID =
            UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID CHAR_UUID =
            UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final int MAX_CONTINUOUS_MS = 10 * 60 * 1000;
    private static final int IDLE_STOP_MS = 30 * 1000;
    private static final int KEEPALIVE_MS = 1400;
    private static final int MAX_CAP = 100;
    private static final int MAX_MODE = 6;
    /** 说明书里的 5 个档位大致对应的强度百分比，用于按上限裁剪可选档位 */
    private static final int[] LEVEL_PERCENTS = {30, 45, 65, 80, 100};

    private static final String CHANNEL_ID = "toybridge";
    private static final int NOTIF_ID = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic chr;
    private volatile boolean ready = false;
    private volatile int maxPercent = 100;
    private volatile int levelPercent = 0; // 手动强度 0-100
    private volatile int mode = 0;         // 0=手动强度，1-5=振动模式，6=智能模式
    private volatile int patternLevel = 0; // 模式档位 1-5
    private volatile long sessionStartedAt = 0L;
    private volatile long lastCommandAt = 0L;

    private NotificationManager notifManager;
    private ServerSocket httpServer;
    private volatile boolean httpRunning = false;
    private PowerManager.WakeLock wakeLock;

    private final Runnable keepAlive = new Runnable() {
        @Override
        public void run() {
            handler.postDelayed(this, KEEPALIVE_MS);
            if (!ready) return;
            boolean active = mode > 0 || levelPercent > 0;
            if (!active) return;
            long now = System.currentTimeMillis();
            if (now - lastCommandAt > IDLE_STOP_MS
                    || now - sessionStartedAt > MAX_CONTINUOUS_MS) {
                stopOutputInternal(true);
                return;
            }
            if (mode > 0) {
                writePatternFrame(mode, patternLevel);
            } else {
                writeScaleFrame(percentToRaw(levelPercent));
            }
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (g != gatt) return;
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try {
                    g.discoverServices();
                } catch (Exception e) {
                    Log.w(TAG, "discoverServices", e);
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post(() -> {
                    stopOutputInternal(false);
                    ready = false;
                    chr = null;
                    updateNotification();
                });
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt) return;
            handler.post(() -> {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    ready = false;
                    updateNotification();
                    return;
                }
                BluetoothGattService svc = g.getService(SERVICE_UUID);
                chr = svc == null ? null : svc.getCharacteristic(CHAR_UUID);
                ready = chr != null;
                if (ready) {
                    writeScaleFrame(0); // 连上先发一次停止，避免残留震动
                }
                updateNotification();
            });
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        notifManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        createChannel();
        SharedPreferences sp = getSharedPreferences("toy", MODE_PRIVATE);
        maxPercent = clampCap(sp.getInt("maxPercent", MAX_CAP));
        try {
            startForegroundCompat(buildNotification());
        } catch (SecurityException e) {
            // 没有 BLUETOOTH_CONNECT 等权限时 Android 14+ 会拒绝 connectedDevice 前台服务；
            // 交给界面层先授权再重试，不让进程直接崩。
            Log.e(TAG, "startForeground denied", e);
            stopSelf();
            return;
        }
        startHttpServer();
        handler.postDelayed(keepAlive, KEEPALIVE_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CONNECT.equals(action)) {
            connect(intent.getStringExtra(EXTRA_ADDRESS));
        } else if (ACTION_STOP.equals(action)) {
            handler.post(() -> stopOutputInternal(true));
        } else if (ACTION_SET_CAP.equals(action)) {
            int cap = intent.getIntExtra(EXTRA_CAP, maxPercent);
            handler.post(() -> setCap(cap));
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        httpRunning = false;
        try {
            if (httpServer != null) httpServer.close();
        } catch (Exception ignored) {
        }
        handler.removeCallbacksAndMessages(null);
        try {
            if (gatt != null) gatt.close();
        } catch (Exception ignored) {
        }
        gatt = null;
        chr = null;
        ready = false;
        releaseWakeLock();
        stopForeground(true);
        super.onDestroy();
    }

    // ---------------- BLE ----------------

    @SuppressLint("MissingPermission")
    private void connect(String address) {
        if (address == null) return;
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (Exception ignored) {
            }
            gatt = null;
        }
        ready = false;
        chr = null;
        levelPercent = 0;
        mode = 0;
        patternLevel = 0;
        sessionStartedAt = 0;
        lastCommandAt = 0;
        releaseWakeLock();
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            updateNotification();
            return;
        }
        try {
            BluetoothDevice dev = adapter.getRemoteDevice(address);
            gatt = dev.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (Exception e) {
            Log.w(TAG, "connectGatt", e);
        }
        updateNotification();
    }

    private void writeBytes(byte[] frame) {
        if (!ready || gatt == null || chr == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(chr, frame,
                        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            } else {
                chr.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                chr.setValue(frame);
                gatt.writeCharacteristic(chr);
            }
        } catch (Exception e) {
            Log.w(TAG, "writeFrame", e);
        }
    }

    /** 手动强度帧：55 04 00 00 01 <raw> AA；raw=0 即停止帧 */
    private void writeScaleFrame(int raw) {
        raw = Math.max(0, Math.min(255, raw));
        writeBytes(new byte[]{
                0x55, 0x04, 0x00, 0x00,
                (byte) (raw > 0 ? 0x01 : 0x00),
                (byte) (raw & 0xff),
                (byte) 0xAA
        });
    }

    /** 模式/档位帧：55 03 00 00 <mode 1-6> <level 1-5> 00 */
    private void writePatternFrame(int m, int l) {
        m = Math.max(1, Math.min(MAX_MODE, m));
        l = Math.max(1, Math.min(5, l));
        writeBytes(new byte[]{0x55, 0x03, 0x00, 0x00, (byte) m, (byte) l, 0x00});
    }

    private static int percentToRaw(int percent) {
        int raw = Math.round(percent / 100f * 255f);
        return Math.max(0, Math.min(255, raw));
    }

    private static int clampCap(int cap) {
        return Math.max(0, Math.min(MAX_CAP, cap));
    }

    /** 上限 >= 某个档位百分比(30/45/65/80/100)时，允许使用到那个档位 */
    private static int maxPatternLevel(int cap) {
        int n = 0;
        for (int p : LEVEL_PERCENTS) {
            if (p <= cap) n++;
        }
        return n;
    }

    // ---------------- 控制/安全 ----------------

    private boolean beginSessionIfAllowed() {
        long now = System.currentTimeMillis();
        boolean active = mode > 0 || levelPercent > 0;
        if (!active || sessionStartedAt == 0) {
            sessionStartedAt = now;
        } else if (now - sessionStartedAt > MAX_CONTINUOUS_MS) {
            stopOutputInternal(true);
            return false;
        }
        return true;
    }

    private void setLevel(int percent) {
        if (percent <= 0) {
            stopOutputInternal(true);
            return;
        }
        if (!ready) return;
        if (percent > maxPercent) percent = maxPercent;
        if (percent <= 0) {
            stopOutputInternal(true);
            return;
        }
        if (!beginSessionIfAllowed()) return;
        mode = 0;
        patternLevel = 0;
        levelPercent = percent;
        lastCommandAt = System.currentTimeMillis();
        writeScaleFrame(percentToRaw(percent));
        acquireWakeLock();
        updateNotification();
    }

    private void setPattern(int m, int l) {
        if (m <= 0) {
            stopOutputInternal(true);
            return;
        }
        if (!ready) return;
        m = Math.max(1, Math.min(MAX_MODE, m));
        int maxL = maxPatternLevel(maxPercent);
        if (maxL <= 0) {
            stopOutputInternal(true);
            return;
        }
        l = Math.max(1, Math.min(maxL, l));
        if (!beginSessionIfAllowed()) return;
        levelPercent = 0;
        mode = m;
        patternLevel = l;
        lastCommandAt = System.currentTimeMillis();
        writePatternFrame(m, l);
        acquireWakeLock();
        updateNotification();
    }

    private void setCap(int cap) {
        cap = clampCap(cap);
        maxPercent = cap;
        SharedPreferences sp = getSharedPreferences("toy", MODE_PRIVATE);
        sp.edit().putInt("maxPercent", cap).apply();
        if (mode > 0) {
            int maxL = maxPatternLevel(cap);
            if (maxL <= 0) {
                stopOutputInternal(true);
            } else if (patternLevel > maxL) {
                setPattern(mode, maxL);
            }
        } else if (levelPercent > maxPercent) {
            if (cap <= 0) {
                stopOutputInternal(true);
            } else {
                setLevel(cap);
            }
        }
        updateNotification();
    }

    private void stopOutputInternal(boolean sendStop) {
        boolean had = levelPercent > 0 || mode > 0;
        levelPercent = 0;
        mode = 0;
        patternLevel = 0;
        sessionStartedAt = 0;
        lastCommandAt = 0;
        if (sendStop && ready) {
            writeScaleFrame(0);
        }
        releaseWakeLock();
        if (had) updateNotification();
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "toybridge:active");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(MAX_CONTINUOUS_MS + 60000L);
            }
        } catch (Exception e) {
            Log.w(TAG, "wakeLock acquire", e);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 通知 ----------------

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "艾娃桥", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("艾娃蓝牙桥运行状态");
        notifManager.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        String text;
        if (ready && mode > 0) {
            text = "已连接 · " + (mode == 6 ? "智能模式" : "模式 " + mode)
                    + " · 档位 " + patternLevel + " / 上限 " + maxPercent + "%";
        } else if (ready && levelPercent > 0) {
            text = "已连接 · 强度 " + levelPercent + "% / 上限 " + maxPercent + "%";
        } else if (ready) {
            text = "已连接 · 上限 " + maxPercent + "%";
        } else {
            text = "等待连接 · 上限 " + maxPercent + "%";
        }
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("艾娃桥")
                .setContentText(text)
                .setOngoing(true)
                .build();
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        try {
            notifManager.notify(NOTIF_ID, buildNotification());
        } catch (Exception e) {
            Log.w(TAG, "notify", e);
        }
    }

    // ---------------- 本地 HTTP ----------------

    private void startHttpServer() {
        httpRunning = true;
        Thread t = new Thread(() -> {
            try {
                httpServer = new ServerSocket();
                httpServer.setReuseAddress(true);
                httpServer.bind(new InetSocketAddress(
                        InetAddress.getByName("127.0.0.1"), PORT));
                while (httpRunning) {
                    Socket s = httpServer.accept();
                    handleClient(s);
                }
            } catch (Exception e) {
                if (httpRunning) Log.e(TAG, "http server", e);
            }
        }, "toy-http");
        t.setDaemon(true);
        t.start();
    }

    private void handleClient(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(2000);
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = in.readLine();
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String path = parts[1];
            String query = "";
            int qi = path.indexOf('?');
            if (qi >= 0) {
                query = path.substring(qi + 1);
                path = path.substring(0, qi);
            }
            Map<String, String> params = parseQuery(query);
            if (!TOKEN.equals(params.get("token"))) {
                respond(sock, 403, "{\"error\":\"bad token\"}");
                return;
            }
            if ("/status".equals(path)) {
                respond(sock, 200, statusJson());
            } else if ("/set".equals(path)) {
                int lv = parseInt(params.get("level"), 0);
                if (lv < 0) lv = 0;
                if (lv > maxPercent) lv = maxPercent;
                final int target = lv;
                handler.post(() -> setLevel(target));
                respond(sock, 200, "{\"ok\":true,\"level\":" + target + "}");
            } else if ("/mode".equals(path)) {
                int m = parseInt(params.get("mode"), 0);
                int l = parseInt(params.get("level"), 1);
                final int fm = m;
                final int fl = l;
                handler.post(() -> setPattern(fm, fl));
                respond(sock, 200, "{\"ok\":true,\"mode\":" + fm + ",\"level\":" + fl + "}");
            } else if ("/stop".equals(path)) {
                handler.post(() -> stopOutputInternal(true));
                respond(sock, 200, "{\"ok\":true,\"stopped\":true}");
            } else {
                respond(sock, 404, "{\"error\":\"not found\"}");
            }
        } catch (Exception e) {
            Log.w(TAG, "http client", e);
        }
    }

    private String statusJson() {
        JSONObject o = new JSONObject();
        try {
            long now = System.currentTimeMillis();
            o.put("connected", ready);
            o.put("level", levelPercent);
            o.put("mode", mode);
            o.put("patternLevel", patternLevel);
            o.put("max", maxPercent);
            o.put("maxPatternLevel", maxPatternLevel(maxPercent));
            o.put("sessionLeftSec",
                    sessionStartedAt > 0
                            ? Math.max(0, (MAX_CONTINUOUS_MS - (now - sessionStartedAt)) / 1000)
                            : 0);
            o.put("idleLeftSec",
                    lastCommandAt > 0
                            ? Math.max(0, (IDLE_STOP_MS - (now - lastCommandAt)) / 1000)
                            : 0);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    private static Map<String, String> parseQuery(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null || q.isEmpty()) return m;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            try {
                if (i >= 0) {
                    m.put(URLDecoder.decode(kv.substring(0, i), "UTF-8"),
                            URLDecoder.decode(kv.substring(i + 1), "UTF-8"));
                } else {
                    m.put(URLDecoder.decode(kv, "UTF-8"), "");
                }
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static void respond(Socket s, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "ERR") + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + b.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = s.getOutputStream();
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
