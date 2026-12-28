package io.github.tsangasuna.cameratoolkit;

import android.app.Application;
import android.content.ContentResolver;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry for ColorOS camera (com.oplus.camera, tested on 6.020.951 / OnePlus Ace 5 ColorOS 16).
 *
 * HDR: CameraSettingsConfig.getOptionKeyDefaultValue("pref_camera_hdr_mode_key", isFront) gives the
 * default HDR mode at camera startup ("auto" on stock). We return "off" and force the stored value to
 * "off" once per camera process.
 * JPEG quality: every JPEG/HEIF quality request path calls CameraConfig.j(default, key) with
 * "com.oplus.jpeg.quality.value". We return the user selected quality (30-100).
 * Diagnostics: every hook records OK or the exception text; a snapshot is written to
 * Android/data/io.github.tsangasuna.cameratoolkit/files/hook_status.txt (camera process) and
 * hook_status_gallery.txt (gallery process) and logged once under the [CameraToolkit] tag.
 */
public class XposedEntry implements IXposedHookLoadPackage {

    private static final String TAG = "[CameraToolkit] ";
    private static final String CAMERA_PKG = "com.oplus.camera";
    private static final String GALLERY_PKG = "com.coloros.gallery3d";
    private static final String MODULE_PKG = "io.github.tsangasuna.cameratoolkit";
    private static final String PREFS_AUTHORITY = "io.github.tsangasuna.cameratoolkit.prefs";
    private static final String CONFIG_REL_PATH = "Android/data/io.github.tsangasuna.cameratoolkit/files/config.txt";
    private static final String STATUS_REL_PATH = "Android/data/io.github.tsangasuna.cameratoolkit/files/hook_status.txt";
    private static final String GALLERY_STATUS_REL_PATH = "Android/data/io.github.tsangasuna.cameratoolkit/files/hook_status_gallery.txt";
    private static final String HDR_KEY = "pref_camera_hdr_mode_key";
    private static final String JPEG_QUALITY_KEY = "com.oplus.jpeg.quality.value";
    private static final String DATA_MANAGER_CLS = "com.oplus.camera.data.DataManager";
    private static final String DATA_KEY_CLS = "t6.a";
    private static final String HDR_DATA_KEY_HOLDER = "v8.a";
    private static final long CACHE_TTL_MS = 1000L;

    private XSharedPreferences prefs;
    private boolean hdrForced = false;
    private Object hdrDataKey;
    private boolean hdrKeyTried = false;
    private long lastLoad = 0L;
    private boolean hdrOff = MainActivity.DEF_HDR_OFF;
    private int quality = MainActivity.DEF_JPEG_QUALITY;
    private final Map<String, String> diag = new LinkedHashMap<>();
    private volatile int hdrWriteGuards = 0;
    private volatile int hdrReadGuards = 0;
    private boolean statusLogged = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (GALLERY_PKG.equals(lpparam.packageName)) {
            hookGalleryHasselblad(lpparam.classLoader);
            writeStatus("gallery", GALLERY_STATUS_REL_PATH);
            return;
        }
        if (!CAMERA_PKG.equals(lpparam.packageName)) {
            return;
        }
        try {
            prefs = new XSharedPreferences(MODULE_PKG, MainActivity.PREFS);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "prefs init failed: " + t);
        }
        hookHdrDefault(lpparam.classLoader);
        hookJpegQuality(lpparam.classLoader);
        hookDataManager(lpparam.classLoader);
        hookResume(lpparam.classLoader);
        writeStatus("camera", STATUS_REL_PATH);
    }

    private Application currentApp() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            return app instanceof Application ? (Application) app : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Config sources in order: external config file (camera has MANAGE_EXTERNAL_STORAGE) > provider > XSharedPreferences. */
    private void refreshConfig() {
        long now = System.currentTimeMillis();
        if (now - lastLoad < CACHE_TTL_MS) {
            return;
        }
        lastLoad = now;
        boolean hdr = MainActivity.DEF_HDR_OFF;
        int q = MainActivity.DEF_JPEG_QUALITY;
        boolean loaded = false;

        try {
            File f = new File(Environment.getExternalStorageDirectory(), CONFIG_REL_PATH);
            if (f.exists()) {
                BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
                String line;
                while ((line = br.readLine()) != null) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if (MainActivity.KEY_HDR_OFF.equals(k)) {
                        hdr = "1".equals(v);
                    } else if (MainActivity.KEY_JPEG_QUALITY.equals(k)) {
                        try {
                            q = Integer.parseInt(v);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                br.close();
                loaded = true;
            }
        } catch (Throwable ignored) {
        }

        if (!loaded) {
            try {
                Application app = currentApp();
                if (app != null) {
                    ContentResolver cr = app.getContentResolver();
                    Bundle b = cr.call(Uri.parse("content://" + PREFS_AUTHORITY), "get", null, null);
                    if (b != null) {
                        hdr = b.getBoolean(MainActivity.KEY_HDR_OFF, hdr);
                        q = b.getInt(MainActivity.KEY_JPEG_QUALITY, q);
                        loaded = true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!loaded && prefs != null) {
            try {
                prefs.reload();
                hdr = prefs.getBoolean(MainActivity.KEY_HDR_OFF, hdr);
                q = prefs.getInt(MainActivity.KEY_JPEG_QUALITY, q);
            } catch (Throwable ignored) {
            }
        }

        hdrOff = hdr;
        quality = Math.max(MainActivity.MIN_JPEG_QUALITY, Math.min(q, MainActivity.MAX_JPEG_QUALITY));
    }

    private void diagOk(String name) {
        diag.put(name, "OK");
    }

    private void diagFail(String name, Throwable t) {
        diag.put(name, "FAIL " + t);
    }

    /** Install one hook and record OK / the exact failure reason for the diagnostics file. */
    private void hookMethod(String name, ClassLoader cl, String className, String methodName,
                            Object... parameterTypesAndCallback) {
        try {
            XposedHelpers.findAndHookMethod(className, cl, methodName, parameterTypesAndCallback);
            diagOk(name);
            XposedBridge.log(TAG + name + " installed");
        } catch (Throwable t) {
            diagFail(name, t);
            XposedBridge.log(TAG + name + " failed: " + t);
        }
    }

    private Object getHdrDataKey(ClassLoader cl) {
        if (hdrDataKey != null || hdrKeyTried) {
            return hdrDataKey;
        }
        hdrKeyTried = true;
        try {
            hdrDataKey = XposedHelpers.getStaticObjectField(
                    XposedHelpers.findClass(HDR_DATA_KEY_HOLDER, cl), "h");
        } catch (Throwable t) {
            diagFail("hdrDataKey", t);
            XposedBridge.log(TAG + "HDR DataKey lookup failed: " + t);
        }
        return hdrDataKey;
    }

    private boolean isHdrKey(ClassLoader cl, Object key) {
        Object hk = getHdrDataKey(cl);
        return hk != null && hk == key;
    }

    /** Write "off" to the camera's HDR DataKey (DataManager.g(v8.a.h, "off")). */
    private boolean enforceHdrOff(ClassLoader cl) {
        try {
            Object key = getHdrDataKey(cl);
            if (key == null) {
                diag.put("enforceHdrOff", "FAIL hdrDataKey unavailable");
                return false;
            }
            Object dm = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass(DATA_MANAGER_CLS, cl), "getInstance");
            XposedHelpers.callMethod(dm, "g", key, "off");
            diagOk("enforceHdrOff");
            return true;
        } catch (Throwable t) {
            diagFail("enforceHdrOff", t);
            XposedBridge.log(TAG + "enforce HDR off failed: " + t);
            return false;
        }
    }

    private void forceHdrOffOnce(ClassLoader cl) {
        if (hdrForced) {
            return;
        }
        hdrForced = true;
        boolean ok = enforceHdrOff(cl);
        diag.put("hdrForceAtStartup", ok ? "OK" : "FAIL");
        XposedBridge.log(TAG + (ok ? "HDR forced off at startup" : "HDR force at startup FAILED"));
        writeStatus("camera", STATUS_REL_PATH);
    }

    /**
     * Keep HDR off even if camera preferences are reset while the process is alive
     * (OPCameraPro "apply" or the Hasselblad guide can write "auto" back).
     */
    private void hookDataManager(ClassLoader cl) {
        hookMethod("dataManager.g", cl, DATA_MANAGER_CLS, "g", DATA_KEY_CLS, Object.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length >= 2) {
                    refreshConfig();
                    if (hdrOff && isHdrKey(cl, param.args[0])) {
                        param.args[1] = "off";
                        if (++hdrWriteGuards == 1) {
                            XposedBridge.log(TAG + "HDR write guard triggered");
                        }
                    }
                }
            }
        });
        hookMethod("dataManager.h", cl, DATA_MANAGER_CLS, "h", DATA_KEY_CLS, Object.class, boolean.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length >= 2) {
                    refreshConfig();
                    if (hdrOff && isHdrKey(cl, param.args[0])) {
                        param.args[1] = "off";
                        if (++hdrWriteGuards == 1) {
                            XposedBridge.log(TAG + "HDR write guard triggered");
                        }
                    }
                }
            }
        });
        hookMethod("dataManager.c", cl, DATA_MANAGER_CLS, "c", DATA_KEY_CLS, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length >= 1) {
                    refreshConfig();
                    if (hdrOff && isHdrKey(cl, param.args[0])) {
                        param.setResult("off");
                        if (++hdrReadGuards == 1) {
                            XposedBridge.log(TAG + "HDR read guard triggered");
                        }
                    }
                }
            }
        });
        hookMethod("dataManager.b", cl, DATA_MANAGER_CLS, "b", DATA_KEY_CLS, Object.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length >= 1) {
                    refreshConfig();
                    if (hdrOff && isHdrKey(cl, param.args[0])) {
                        param.setResult("off");
                        if (++hdrReadGuards == 1) {
                            XposedBridge.log(TAG + "HDR read guard triggered");
                        }
                    }
                }
            }
        });
    }

    private void hookResume(ClassLoader cl) {
        String[] candidates = {"j6.y", "com.oplus.camera.Camera"};
        StringBuilder fails = new StringBuilder();
        for (String cls : candidates) {
            try {
                XposedHelpers.findAndHookMethod(cls, cl, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        refreshConfig();
                        if (hdrOff) {
                            boolean ok = enforceHdrOff(cl);
                            diag.put("hdrForceOnResume", ok ? "OK" : "FAIL");
                            writeStatus("camera", STATUS_REL_PATH);
                        }
                    }
                });
                diag.put("resumeGuard", "OK on " + cls);
                XposedBridge.log(TAG + "Resume HDR guard installed on " + cls);
                return;
            } catch (Throwable t) {
                if (fails.length() > 0) {
                    fails.append("; ");
                }
                fails.append(cls).append(": ").append(t);
                XposedBridge.log(TAG + "Resume HDR guard failed on " + cls + ": " + t);
            }
        }
        diag.put("resumeGuard", "FAIL " + fails);
    }

    private void hookHdrDefault(ClassLoader cl) {
        hookMethod("hdrDefaultHook", cl, "com.oplus.camera.common.config.CameraSettingsConfig",
                "getOptionKeyDefaultValue", String.class, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 0 && HDR_KEY.equals(param.args[0])) {
                            refreshConfig();
                            if (hdrOff) {
                                forceHdrOffOnce(cl);
                                param.setResult("off");
                            }
                        }
                    }
                });
    }

    private static final String[] HASSELBLAD_TAGS = {
            "com.oplus.camera.support.custom.hasselblad.watermark",
            "com.oplus.use.hasselblad.style.support",
            "com.oplus.professional.use.hasselblad.style.support",
            "com.oplus.camera.hasselblad.super.definition.support",
    };

    private static boolean isHasselbladTag(Object arg) {
        if (!(arg instanceof String)) {
            return false;
        }
        for (String tag : HASSELBLAD_TAGS) {
            if (tag.equals(arg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Gallery (coloros.gallery3d) gates the "哈苏定制水印" watermark section and rendering on
     * vendor tag / feature flags that are off on non-Hasselblad devices like Ace 5.
     * Force the Hasselblad tags on inside the gallery process.
     */
    private void hookGalleryHasselblad(ClassLoader cl) {
        hookMethod("galleryBaseProcessUnitSDK.getVendorTagConfig", cl,
                "com.oplus.ocs.camera.ipusdk.processunit.BaseProcessUnitSDK", "getVendorTagConfig",
                String.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length == 1 && isHasselbladTag(param.args[0])) {
                            param.setResult("1");
                        }
                    }
                });
        hookMethod("galleryApsUtils.getVendorTagConfig", cl,
                "com.oplus.ocs.camera.consumer.apsAdapter.adapter.ApsUtils", "getVendorTagConfig",
                String.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length == 1 && isHasselbladTag(param.args[0])) {
                            param.setResult("1");
                        }
                    }
                });
    }

    private void hookJpegQuality(ClassLoader cl) {
        hookMethod("jpegQualityHook", cl, "com.oplus.camera.configure.CameraConfig",
                "j", int.class, String.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length > 1 && JPEG_QUALITY_KEY.equals(param.args[1])) {
                            refreshConfig();
                            param.setResult(quality);
                        }
                    }
                });
    }

    private String versionOf(String pkg) {
        try {
            Application app = currentApp();
            if (app != null) {
                PackageInfo pi = app.getPackageManager().getPackageInfo(pkg, 0);
                return pi.versionName + " (" + pi.versionCode + ")";
            }
        } catch (Throwable ignored) {
        }
        return "unknown";
    }

    /** Snapshot of hook installation results and runtime guard counters for troubleshooting. */
    private void writeStatus(String process, String relPath) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("ColorOS Camera Toolkit hook status\n");
            sb.append("time=").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append('\n');
            sb.append("process=").append(process).append('\n');
            sb.append("device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append(" / Android ").append(Build.VERSION.RELEASE)
                    .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("module=").append(versionOf(MODULE_PKG)).append('\n');
            sb.append("camera=").append(versionOf(CAMERA_PKG)).append('\n');
            for (Map.Entry<String, String> e : diag.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            sb.append("hdrWriteGuards=").append(hdrWriteGuards).append('\n');
            sb.append("hdrReadGuards=").append(hdrReadGuards).append('\n');

            File f = new File(Environment.getExternalStorageDirectory(), relPath);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            fos.close();

            if (!statusLogged) {
                statusLogged = true;
                XposedBridge.log(TAG + "status(" + process + "): " + diag);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "status write failed: " + t);
        }
    }
}
