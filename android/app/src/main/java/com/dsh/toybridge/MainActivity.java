package com.dsh.toybridge;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * 艾娃桥：扫描/选择 Elva，把地址交给 ToyService；
 * 界面控制：最高上限（0-100，仅 App 可改）、模式 0-6（0=手动强度，1-5=振动模式，6=智能模式）、
 * 模式档位 1-5、手动强度 0-100；状态从本地 HTTP 轮询。
 */
public class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_ENABLE_BT = 1002;
    private static final int[] LEVEL_PERCENTS = {30, 45, 65, 80, 100};

    private TextView status;
    private TextView capLabel;
    private TextView modeLabel;
    private TextView modeLevelLabel;
    private TextView levelLabel;
    private SeekBar capSeek;
    private SeekBar modeSeek;
    private SeekBar modeLevelSeek;
    private SeekBar levelSeek;
    private ListView devicesView;
    private Button btnStop;

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private final ArrayList<BluetoothDevice> found = new ArrayList<>();
    private final ArrayList<String> foundLabels = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;
    private boolean scanning = false;
    private boolean suppress = false;
    private boolean connected = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int maxPatternLevel() {
        int cap = capSeek == null ? 100 : capSeek.getProgress();
        int n = 0;
        for (int p : LEVEL_PERCENTS) {
            if (p <= cap) n++;
        }
        return n;
    }

    private final Runnable scanTimeout = new Runnable() {
        @Override
        public void run() {
            if (!scanning) return;
            stopScan();
            status.setText("扫描结束，没选设备。再点一次「扫描设备」。");
        }
    };

    private final Runnable pollStatus = new Runnable() {
        @Override
        public void run() {
            httpGet("/status", body -> {
                if (body == null) {
                    connected = false;
                    updateControls();
                    return;
                }
                try {
                    JSONObject o = new JSONObject(body);
                    boolean conn = o.optBoolean("connected", false);
                    int level = o.optInt("level", 0);
                    int mode = o.optInt("mode", 0);
                    int plevel = o.optInt("patternLevel", 0);
                    int mx = o.optInt("max", 100);
                    StringBuilder sb = new StringBuilder();
                    sb.append(conn ? "已连接 Elva" : "桥已启动，未连接");
                    if (mode > 0) {
                        sb.append(mode == 6 ? " · 智能模式" : " · 模式 " + mode)
                                .append(" · 档位 ").append(plevel);
                    } else {
                        sb.append(" · 手动强度 ").append(level).append("%");
                    }
                    sb.append(" · 上限 ").append(mx).append("%");
                    if (conn && (mode > 0 || level > 0)) {
                        sb.append(" · 本轮剩 ").append(o.optInt("sessionLeftSec", 0)).append("s");
                        sb.append(" · 空闲停 ").append(o.optInt("idleLeftSec", 0)).append("s");
                    }
                    status.setText(sb.toString());
                    connected = conn;
                    updateControls();
                } catch (Exception ignored) {
                }
            });
            handler.postDelayed(this, 1000);
        }
    };

    @SuppressLint("MissingPermission")
    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice d = result.getDevice();
            if (d == null) return;
            String addr = d.getAddress();
            String name = d.getName();
            final String label = (name == null || name.isEmpty() ? "(无名)" : name)
                    + "  " + addr + "  RSSI " + result.getRssi();
            runOnUiThread(() -> {
                for (BluetoothDevice x : found) {
                    if (addr.equals(x.getAddress())) return;
                }
                found.add(d);
                foundLabels.add(label);
                listAdapter.notifyDataSetChanged();
            });
        }

        @Override
        public void onScanFailed(int errorCode) {
            runOnUiThread(() -> {
                scanning = false;
                status.setText("扫描失败 code=" + errorCode);
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        capLabel = findViewById(R.id.capLabel);
        modeLabel = findViewById(R.id.modeLabel);
        modeLevelLabel = findViewById(R.id.modeLevelLabel);
        levelLabel = findViewById(R.id.levelLabel);
        capSeek = findViewById(R.id.capSeek);
        modeSeek = findViewById(R.id.modeSeek);
        modeLevelSeek = findViewById(R.id.modeLevelSeek);
        levelSeek = findViewById(R.id.levelSeek);
        devicesView = findViewById(R.id.devices);
        Button btnScan = findViewById(R.id.btnScan);
        btnStop = findViewById(R.id.btnStop);

        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = bm == null ? null : bm.getAdapter();

        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, foundLabels);
        devicesView.setAdapter(listAdapter);
        devicesView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= found.size()) return;
            BluetoothDevice dev = found.get(position);
            stopScan();
            connectTo(dev);
        });

        SharedPreferences sp = getSharedPreferences("toy", MODE_PRIVATE);
        int cap = Math.max(0, Math.min(100, sp.getInt("maxPercent", 100)));
        capSeek.setProgress(cap);
        capLabel.setText("最高上限：" + cap + "%");
        modeSeek.setProgress(0);
        modeLevelSeek.setProgress(1);
        levelSeek.setProgress(0);
        modeLabel.setText("模式：手动强度（0-100%）");
        modeLevelLabel.setText("模式档位：1 / " + Math.max(1, maxPatternLevel()));
        levelLabel.setText("手动强度：0%");
        updateControls();

        capSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                onCapChanged(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        modeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || suppress) return;
                onModeChanged(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        modeLevelSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || suppress) return;
                onModeLevelChanged(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        levelSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || suppress) return;
                onLevelChanged(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        btnScan.setOnClickListener(v -> ensurePermissionsAndScan());
        btnStop.setOnClickListener(v -> {
            suppress = true;
            levelSeek.setProgress(0);
            modeSeek.setProgress(0);
            suppress = false;
            onModeChanged(0);
            modeLabel.setText("模式：手动强度（0-100%）");
            levelLabel.setText("手动强度：0%");
            httpGet("/stop", null);
            status.setText("已发送停止");
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(pollStatus);
        handler.post(pollStatus);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(pollStatus);
    }

    @Override
    protected void onDestroy() {
        stopScan();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void updateControls() {
        int m = modeSeek.getProgress();
        boolean hasPattern = maxPatternLevel() > 0;
        modeSeek.setEnabled(connected);
        levelSeek.setEnabled(connected && m == 0);
        modeLevelSeek.setEnabled(connected && m > 0 && hasPattern);

        btnStop.setEnabled(connected);
    }

    private void onCapChanged(int cap) {
        cap = Math.max(0, Math.min(100, cap));
        capLabel.setText("最高上限：" + cap + "%");
        suppress = true;
        if (levelSeek.getProgress() > cap) levelSeek.setProgress(cap);
        int maxL = maxPatternLevel();
        if (maxL <= 0) {
            modeLevelSeek.setProgress(1);
            modeLevelLabel.setText("模式档位：上限太低（至少 30% 才可用模式）");
        } else {
            if (modeLevelSeek.getProgress() > maxL) modeLevelSeek.setProgress(maxL);
            modeLevelLabel.setText("模式档位：" + modeLevelSeek.getProgress() + " / " + maxL);
        }
        suppress = false;
        getSharedPreferences("toy", MODE_PRIVATE).edit().putInt("maxPercent", cap).apply();
        if (hasScanPermissions()) {
            Intent i = new Intent(this, ToyService.class)
                    .setAction(ToyService.ACTION_SET_CAP)
                    .putExtra(ToyService.EXTRA_CAP, cap);
            startForegroundService(i);
        } else {
            status.setText("上限已保存（" + cap + "%）；点「扫描设备」授权后生效");
        }
        updateControls();
    }

    private void onModeChanged(int mode) {
        boolean manual = mode == 0;
        modeLabel.setText(manual ? "模式：手动强度（0-100%）"
                : (mode == 6 ? "模式：智能模式（第6种）" : "模式：" + mode));
        modeLevelLabel.setText(manual ? "模式档位：选模式后启用" : "");
        updateControls();
        if (!manual) {
            int maxL = maxPatternLevel();
            int l = modeLevelSeek.getProgress();
            if (l < 1) l = 1;
            if (l > maxL) l = maxL;
            suppress = true;
            if (l != modeLevelSeek.getProgress()) modeLevelSeek.setProgress(l);
            suppress = false;
            modeLevelLabel.setText(maxL > 0 ? "模式档位：" + l + " / " + maxL : "模式档位：上限太低");
            if (connected && maxL > 0) {
                httpGet("/mode?mode=" + mode + "&level=" + l, null);
            }
        } else if (connected) {
            httpGet("/stop", null);
        }
    }

    private void onModeLevelChanged(int level) {
        int maxL = maxPatternLevel();
        if (maxL <= 0) {
            suppress = true;
            modeLevelSeek.setProgress(1);
            suppress = false;
            return;
        }
        int l = Math.max(1, Math.min(maxL, level));
        if (l != level) {
            suppress = true;
            modeLevelSeek.setProgress(l);
            suppress = false;
        }
        int m = modeSeek.getProgress();
        modeLevelLabel.setText("模式档位：" + l + " / " + maxL);
        if (connected && m > 0) {
            httpGet("/mode?mode=" + m + "&level=" + l, null);
        }
    }

    private void onLevelChanged(int percent) {
        int cap = capSeek.getProgress();
        int p = Math.max(0, Math.min(cap, percent));
        if (p != percent) {
            suppress = true;
            levelSeek.setProgress(p);
            suppress = false;
        }
        levelLabel.setText("手动强度：" + p + "%");
        if (modeSeek.getProgress() != 0) return;
        if (!connected) return;
        if (p <= 0) {
            httpGet("/stop", null);
        } else {
            httpGet("/set?level=" + p, null);
        }
    }

    private void ensurePermissionsAndScan() {
        ArrayList<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (!granted(Manifest.permission.BLUETOOTH_SCAN)) {
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) {
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        } else if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        startScanFlow();
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasScanPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return granted(Manifest.permission.BLUETOOTH_SCAN)
                    && granted(Manifest.permission.BLUETOOTH_CONNECT);
        }
        return granted(Manifest.permission.ACCESS_FINE_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        if (hasScanPermissions()) {
            startScanFlow();
        } else {
            Toast.makeText(this, "需要蓝牙/附近设备权限", Toast.LENGTH_LONG).show();
        }
    }

    private void startScanFlow() {
        if (adapter == null) {
            status.setText("这台手机没有蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            return;
        }
        startScan();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT) {
            if (resultCode == RESULT_OK) {
                startScan();
            } else {
                status.setText("蓝牙没打开");
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        if (scanning) return;
        if (adapter == null || !adapter.isEnabled()) {
            status.setText("蓝牙没打开");
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            status.setText("拿不到 BLE 扫描器");
            return;
        }
        found.clear();
        foundLabels.clear();
        listAdapter.notifyDataSetChanged();
        try {
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanner.startScan(new ArrayList<ScanFilter>(), settings, scanCallback);
            scanning = true;
            status.setText("扫描中… 点列表里的设备连接（先关掉官方 App）");
            handler.postDelayed(scanTimeout, 12000);
        } catch (Exception e) {
            status.setText("扫描失败：" + e.getMessage());
        }
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        handler.removeCallbacks(scanTimeout);
        if (scanning && scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (Exception ignored) {
            }
        }
        scanning = false;
    }

    @SuppressLint("MissingPermission")
    private void connectTo(BluetoothDevice dev) {
        String address = dev.getAddress();
        Intent i = new Intent(this, ToyService.class)
                .setAction(ToyService.ACTION_CONNECT)
                .putExtra(ToyService.EXTRA_ADDRESS, address);
        startForegroundService(i);
        status.setText("正在连接 " + address + "…");
    }

    private void httpGet(String path, java.util.function.Consumer<String> cb) {
        new Thread(() -> {
            String body = null;
            HttpURLConnection c = null;
            try {
                String sep = path.contains("?") ? "&" : "?";
                URL url = new URL("http://127.0.0.1:" + ToyService.PORT + path
                        + sep + "token=" + ToyService.TOKEN);
                c = (HttpURLConnection) url.openConnection();
                c.setConnectTimeout(800);
                c.setReadTimeout(800);
                if (c.getResponseCode() == 200) {
                    BufferedReader r = new BufferedReader(
                            new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                    r.close();
                    body = sb.toString();
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
            final String out = body;
            if (cb != null) {
                runOnUiThread(() -> cb.accept(out));
            }
        }).start();
    }
}
