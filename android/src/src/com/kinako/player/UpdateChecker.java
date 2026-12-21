package com.kinako.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 起動時の自動更新チェック。
 *
 * GitHub の公開リポジトリにある latest.json を見て、新しい版があれば
 * ダイアログで知らせ、了承されたら APK（Base64 テキスト）をダウンロードし、
 * SHA-256 を確認してから PackageInstaller でインストールする。
 * ネットワークが使えないときや応答がおかしいときは黙って何もしない。
 */
public final class UpdateChecker {

    static final String MANIFEST_URL =
            "https://raw.githubusercontent.com/memotan/kinako-player/main/android/latest.json";
    static final String REPO_BASE_URL =
            "https://raw.githubusercontent.com/memotan/kinako-player/main/";

    private static final int MAX_MANIFEST_BYTES = 64 * 1024;
    private static final int MAX_B64_BYTES = 8 * 1024 * 1024;

    /** latest.json の中身。 */
    static final class Manifest {
        final long versionCode;
        final String versionName;
        final String apkB64Path;
        final String sha256;
        final String notes;

        Manifest(long versionCode, String versionName, String apkB64Path,
                 String sha256, String notes) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkB64Path = apkB64Path;
            this.sha256 = sha256;
            this.notes = notes;
        }
    }

    private static boolean checkedThisLaunch = false;
    private static Manifest pendingManifest = null;
    private static boolean dialogShowing = false;
    private static boolean downloading = false;

    private UpdateChecker() {
    }

    // ------------------------------------------------------------------
    // 純粋なロジック（JVM テスト対象）
    // ------------------------------------------------------------------

    private static final Pattern VERSION_CODE_PATTERN =
            Pattern.compile("\"versionCode\"\\s*:\\s*(\\d+)");
    private static final Pattern SHA256_PATTERN =
            Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern APK_PATH_PATTERN =
            Pattern.compile("android/[A-Za-z0-9._\\-/]+\\.apk\\.b64");

    private static Pattern stringFieldPattern(String key) {
        return Pattern.compile(
                "\"" + key + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    }

    /** JSON 文字列の中身（引用符の内側）のエスケープを戻す。 */
    static String unescapeJsonString(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                out.append(c);
                continue;
            }
            char e = s.charAt(++i);
            switch (e) {
                case '"': out.append('"'); break;
                case '\\': out.append('\\'); break;
                case '/': out.append('/'); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'u':
                    if (i + 4 < s.length()) {
                        String hex = s.substring(i + 1, i + 5);
                        try {
                            out.append((char) Integer.parseInt(hex, 16));
                            i += 4;
                        } catch (NumberFormatException bad) {
                            out.append("\\u").append(hex);
                            i += 4;
                        }
                    } else {
                        out.append("\\u");
                    }
                    break;
                default:
                    out.append(e);
                    break;
            }
        }
        return out.toString();
    }

    private static String stringField(String json, String key) {
        Matcher m = stringFieldPattern(key).matcher(json);
        if (!m.find()) return null;
        return unescapeJsonString(m.group(1));
    }

    /** apk_b64 のパスが安全か（android/ 配下、.. なし）を確認する。 */
    static boolean isValidApkPath(String path) {
        if (path == null) return false;
        if (path.contains("..") || path.contains("\\") || path.startsWith("/")) {
            return false;
        }
        return APK_PATH_PATTERN.matcher(path).matches();
    }

    /**
     * latest.json を解析する。必須項目が欠けている・形式がおかしい場合は null。
     * スキーマは平坦なオブジェクト固定なので、項目ごとに取り出す。
     */
    static Manifest parseManifest(String json) {
        if (json == null) return null;
        Matcher vc = VERSION_CODE_PATTERN.matcher(json);
        if (!vc.find()) return null;
        long versionCode;
        try {
            versionCode = Long.parseLong(vc.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (versionCode <= 0) return null;
        String versionName = stringField(json, "versionName");
        String apkB64 = stringField(json, "apk_b64");
        String sha256 = stringField(json, "sha256");
        String notes = stringField(json, "notes");
        if (versionName == null || versionName.trim().isEmpty()) return null;
        if (!isValidApkPath(apkB64)) return null;
        if (sha256 == null || !SHA256_PATTERN.matcher(sha256.trim()).matches()) {
            return null;
        }
        return new Manifest(versionCode, versionName.trim(), apkB64,
                sha256.trim().toLowerCase(java.util.Locale.US),
                notes == null ? "" : notes.trim());
    }

    static boolean isNewer(long manifestVersionCode, long currentVersionCode) {
        return manifestVersionCode > currentVersionCode;
    }

    /** 改行入り Base64 テキストをデコードする。 */
    static byte[] decodeBase64(String text) {
        String cleaned = text.replaceAll("\\s+", "");
        return Base64.decode(cleaned, Base64.DEFAULT);
    }

    static String sha256Hex(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(data);
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    static boolean verifySha256(byte[] data, String expectedHex) {
        if (data == null || expectedHex == null) return false;
        try {
            String actual = sha256Hex(data);
            return actual.equalsIgnoreCase(expectedHex.trim());
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 起動時チェック
    // ------------------------------------------------------------------

    /** 起動時に1回だけ、バックグラウンドで更新を確認する。失敗しても黙る。 */
    public static synchronized void checkOnLaunch(final Activity activity) {
        if (checkedThisLaunch) return;
        checkedThisLaunch = true;
        new Thread(() -> {
            try {
                String json = fetchText(MANIFEST_URL, MAX_MANIFEST_BYTES);
                Manifest manifest = parseManifest(json);
                if (manifest == null) return;
                long current = currentVersionCode(activity);
                if (!isNewer(manifest.versionCode, current)) return;
                synchronized (UpdateChecker.class) {
                    pendingManifest = manifest;
                }
                activity.runOnUiThread(() -> showUpdateDialog(activity));
            } catch (Throwable ignored) {
                // オフライン等。黙って何もしない。
            }
        }, "update-check").start();
    }

    /**
     * 設定画面から戻ってきたとき用。インストール許可待ちの更新があり、
     * 許可が下りていれば、もう一度ダイアログを出す。
     */
    public static void onResume(Activity activity) {
        Manifest manifest;
        synchronized (UpdateChecker.class) {
            manifest = pendingManifest;
        }
        if (manifest == null || dialogShowing || downloading) return;
        if (activity.getPackageManager().canRequestPackageInstalls()) {
            showUpdateDialog(activity);
        }
    }

    private static long currentVersionCode(Context context) throws Exception {
        return context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0)
                .getLongVersionCode();
    }

    private static void showUpdateDialog(final Activity activity) {
        final Manifest manifest;
        synchronized (UpdateChecker.class) {
            manifest = pendingManifest;
            if (manifest == null || dialogShowing || downloading) return;
            dialogShowing = true;
        }
        if (activity.isFinishing() || activity.isDestroyed()) {
            synchronized (UpdateChecker.class) {
                dialogShowing = false;
            }
            return;
        }
        StringBuilder message = new StringBuilder();
        message.append("バージョン ").append(manifest.versionName)
                .append(" が利用できます。");
        if (!manifest.notes.isEmpty()) {
            message.append("\n\n").append(manifest.notes);
        }
        new AlertDialog.Builder(activity)
                .setTitle("新しいバージョンがあります")
                .setMessage(message.toString())
                .setPositiveButton("更新する", (dialog, which) -> {
                    synchronized (UpdateChecker.class) {
                        dialogShowing = false;
                    }
                    startUpdate(activity, manifest);
                })
                .setNegativeButton("あとで", (dialog, which) -> {
                    synchronized (UpdateChecker.class) {
                        dialogShowing = false;
                        pendingManifest = null;
                    }
                })
                .setOnCancelListener(dialog -> {
                    synchronized (UpdateChecker.class) {
                        dialogShowing = false;
                        pendingManifest = null;
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------
    // ダウンロードとインストール
    // ------------------------------------------------------------------

    private static void startUpdate(final Activity activity,
                                    final Manifest manifest) {
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                showInstallPermissionDialog(activity);
                return;
            }
        } catch (Throwable e) {
            showFailure(activity);
            return;
        }
        synchronized (UpdateChecker.class) {
            if (downloading) return;
            downloading = true;
        }
        ProgressBar progress = new ProgressBar(activity);
        progress.setIndeterminate(true);
        int pad = (int) (24 * activity.getResources()
                .getDisplayMetrics().density);
        progress.setPadding(pad, pad, pad, pad);
        final AlertDialog progressDialog = new AlertDialog.Builder(activity)
                .setTitle("更新")
                .setMessage("ダウンロード中…")
                .setView(progress)
                .setCancelable(false)
                .show();

        new Thread(() -> {
            try {
                String b64 = fetchText(REPO_BASE_URL + manifest.apkB64Path,
                        MAX_B64_BYTES);
                byte[] apk = decodeBase64(b64);
                if (apk == null || apk.length == 0
                        || !verifySha256(apk, manifest.sha256)) {
                    throw new IllegalStateException("sha256 mismatch");
                }
                activity.runOnUiThread(() -> {
                    dismissQuietly(progressDialog);
                    synchronized (UpdateChecker.class) {
                        downloading = false;
                        pendingManifest = null;
                    }
                    installApk(activity, apk);
                });
            } catch (Throwable e) {
                activity.runOnUiThread(() -> {
                    dismissQuietly(progressDialog);
                    synchronized (UpdateChecker.class) {
                        downloading = false;
                        pendingManifest = null;
                    }
                    showFailure(activity);
                });
            }
        }, "update-download").start();
    }

    private static void showInstallPermissionDialog(final Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity)
                .setTitle("インストールの許可が必要です")
                .setMessage("更新をインストールするには、設定で"
                        + "「このアプリからのインストールを許可」を"
                        + "オンにしてください。\n"
                        + "オンにしてからこのアプリに戻ると、"
                        + "もう一度更新の確認が出ます。")
                .setPositiveButton("設定を開く", (dialog, which) -> {
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(intent);
                    } catch (Throwable e) {
                        showFailure(activity);
                    }
                })
                .setNegativeButton("キャンセル", (dialog, which) -> {
                    synchronized (UpdateChecker.class) {
                        pendingManifest = null;
                    }
                })
                .setOnCancelListener(dialog -> {
                    synchronized (UpdateChecker.class) {
                        pendingManifest = null;
                    }
                })
                .show();
    }

    /** PackageInstaller のセッション経由で APK をインストールする。 */
    private static void installApk(Activity activity, byte[] apk) {
        PackageInstaller installer =
                activity.getPackageManager().getPackageInstaller();
        int sessionId = -1;
        try {
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(
                            PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(activity.getPackageName());
            params.setSize(apk.length);
            if (Build.VERSION.SDK_INT >= 31) {
                // 確認画面はシステム側のものを使う（ユーザー確認は必須のまま）。
                params.setRequireUserAction(
                        PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            }
            sessionId = installer.createSession(params);
            try (PackageInstaller.Session session =
                         installer.openSession(sessionId)) {
                try (OutputStream out =
                             session.openWrite("base.apk", 0, apk.length)) {
                    out.write(apk);
                    session.fsync(out);
                }
                Intent resultIntent = new Intent(activity,
                        InstallResultReceiver.class);
                resultIntent.setAction(InstallResultReceiver.ACTION);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) {
                    // システムが結果の extras を書き込むため MUTABLE が必要。
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent pendingIntent = PendingIntent.getBroadcast(
                        activity, sessionId, resultIntent, flags);
                session.commit(pendingIntent.getIntentSender());
            }
        } catch (Throwable e) {
            if (sessionId >= 0) {
                try {
                    installer.abandonSession(sessionId);
                } catch (Throwable ignored) {
                }
            }
            showFailure(activity);
        }
    }

    private static void dismissQuietly(AlertDialog dialog) {
        try {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        } catch (Throwable ignored) {
        }
    }

    private static void showFailure(Context context) {
        try {
            Toast.makeText(context, "更新に失敗しました",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // HTTP
    // ------------------------------------------------------------------

    private static String fetchText(String urlString, int maxBytes)
            throws Exception {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(urlString).openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "kinako-player");
            connection.setRequestProperty("Accept", "text/plain, application/json");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + code);
            }
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, read);
                    if (buffer.size() > maxBytes) {
                        throw new IllegalStateException("too large");
                    }
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
