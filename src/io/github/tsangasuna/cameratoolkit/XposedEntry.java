package io.github.tsangasuna.cameratoolkit;

import android.app.Application;
import android.content.ContentResolver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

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
 */
public class XposedEntry implements IXposedHookLoadPackage {

    private static final String TAG = "[CameraToolkit] ";
    private static final String CAMERA_PKG = "com.oplus.camera";
    private static final String GALLERY_PKG = "com.coloros.gallery3d";
    private static final String MODULE_PKG = "io.github.tsangasuna.cameratoolkit";
    private static final String PREFS_AUTHORITY = "io.github.tsangasuna.cameratoolkit.prefs";
    private static final String CONFIG_REL_PATH = "Android/data/io.github.tsangasuna.cameratoolkit/files/config.txt";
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

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (GALLERY_PKG.equals(lpparam.packageName)) {
            hookGalleryHasselblad(lpparam.classLoader);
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

    private Object getHdrDataKey(ClassLoader cl) {
        if (hdrDataKey != null || hdrKeyTried) {
            return hdrDataKey;
        }
        hdrKeyTried = true;
        try {
            hdrDataKey = XposedHelpers.getStaticObjectField(
                    XposedHelpers.findClass(HDR_DATA_KEY_HOLDER, cl), "h");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "HDR DataKey lookup failed: " + t);
        }
        return hdrDataKey;
    }

    private boolean isHdrKey(ClassLoader cl, Object key) {
        Object hk = getHdrDataKey(cl);
        return hk != null && hk == key;
    }

    /** Write "off" to the camera's HDR DataKey (DataManager.g(v8.a.h, "off")). */
    private void enforceHdrOff(ClassLoader cl) {
        try {
            Object key = getHdrDataKey(cl);
            if (key == null) {
                return;
            }
            Object dm = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass(DATA_MANAGER_CLS, cl), "getInstance");
            XposedHelpers.callMethod(dm, "g", key, "off");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "enforce HDR off failed: " + t);
        }
    }

    private void forceHdrOffOnce(ClassLoader cl) {
        if (hdrForced) {
            return;
        }
        hdrForced = true;
        enforceHdrOff(cl);
        XposedBridge.log(TAG + "HDR forced off at startup");
    }

    /**
     * Keep HDR off even if camera preferences are reset while the process is alive
     * (OPCameraPro "apply" or the Hasselblad guide can write "auto" back).
     */
    private void hookDataManager(ClassLoader cl) {
        try {
            Class<?> dm = XposedHelpers.findClass(DATA_MANAGER_CLS, cl);
            Class<?> keyCls = XposedHelpers.findClass(DATA_KEY_CLS, cl);
            XposedHelpers.findAndHookMethod(dm, "g", keyCls, Object.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 2) {
                        refreshConfig();
                        if (hdrOff && isHdrKey(cl, param.args[0])) {
                            param.args[1] = "off";
                        }
                    }
                }
            });
            XposedHelpers.findAndHookMethod(dm, "h", keyCls, Object.class, boolean.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 2) {
                        refreshConfig();
                        if (hdrOff && isHdrKey(cl, param.args[0])) {
                            param.args[1] = "off";
                        }
                    }
                }
            });
            XposedHelpers.findAndHookMethod(dm, "c", keyCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 1) {
                        refreshConfig();
                        if (hdrOff && isHdrKey(cl, param.args[0])) {
                            param.setResult("off");
                        }
                    }
                }
            });
            XposedHelpers.findAndHookMethod(dm, "b", keyCls, Object.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 1) {
                        refreshConfig();
                        if (hdrOff && isHdrKey(cl, param.args[0])) {
                            param.setResult("off");
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "DataManager HDR guard installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "DataManager HDR guard failed: " + t);
        }
    }

    private void hookResume(ClassLoader cl) {
        String[] candidates = {"j6.y", "com.oplus.camera.Camera"};
        for (String cls : candidates) {
            try {
                XposedHelpers.findAndHookMethod(cls, cl, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        refreshConfig();
                        if (hdrOff) {
                            enforceHdrOff(cl);
                        }
                    }
                });
                XposedBridge.log(TAG + "Resume HDR guard installed on " + cls);
                return;
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Resume HDR guard failed on " + cls + ": " + t);
            }
        }
    }

    private void hookHdrDefault(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.camera.common.config.CameraSettingsConfig", cl,
                    "getOptionKeyDefaultValue", String.class, boolean.class,
                    new XC_MethodHook() {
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
            XposedBridge.log(TAG + "HDR hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "HDR hook failed: " + t);
        }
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
        try {
            Class<?> c = XposedHelpers.findClass(
                    "com.oplus.ocs.camera.ipusdk.processunit.BaseProcessUnitSDK", cl);
            XposedHelpers.findAndHookMethod(c, "getVendorTagConfig", String.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length == 1 && isHasselbladTag(param.args[0])) {
                        param.setResult("1");
                    }
                }
            });
            XposedBridge.log(TAG + "gallery vendor tag hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "gallery vendor tag hook failed: " + t);
        }
        try {
            Class<?> c = XposedHelpers.findClass(
                    "com.oplus.ocs.camera.consumer.apsAdapter.adapter.ApsUtils", cl);
            XposedHelpers.findAndHookMethod(c, "getVendorTagConfig", String.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length == 1 && isHasselbladTag(param.args[0])) {
                        param.setResult("1");
                    }
                }
            });
            XposedBridge.log(TAG + "gallery ApsUtils hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "gallery ApsUtils hook failed: " + t);
        }
    }

    private void hookJpegQuality(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.camera.configure.CameraConfig", cl,
                    "j", int.class, String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 1 && JPEG_QUALITY_KEY.equals(param.args[1])) {
                                refreshConfig();
                                param.setResult(quality);
                            }
                        }
                    });
            XposedBridge.log(TAG + "JPEG hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "JPEG hook failed: " + t);
        }
    }
}
