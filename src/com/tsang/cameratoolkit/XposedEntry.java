package com.tsang.cameratoolkit;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry for ColorOS camera (com.oplus.camera, tested on 6.020.951 / Ace 5 ColorOS 16).
 *
 * 1) HDR: CameraSettingsConfig.getOptionKeyDefaultValue("pref_camera_hdr_mode_key", isFront)
 *    returns the default HDR mode used at camera startup ("auto" on stock). We force "off"
 *    when the module setting is enabled.
 * 2) JPEG quality: every JPEG_QUALITY request path calls CameraConfig.j(default, key) with
 *    "com.oplus.jpeg.quality.value". We return the user selected quality instead.
 */
public class XposedEntry implements IXposedHookLoadPackage {

    private static final String TAG = "[CameraToolkit] ";
    private static final String CAMERA_PKG = "com.oplus.camera";
    private static final String MODULE_PKG = "com.tsang.cameratoolkit";
    private static final String HDR_KEY = "pref_camera_hdr_mode_key";
    private static final String JPEG_QUALITY_KEY = "com.oplus.jpeg.quality.value";

    private XSharedPreferences prefs;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!CAMERA_PKG.equals(lpparam.packageName)) {
            return;
        }
        try {
            prefs = new XSharedPreferences(MODULE_PKG, MainActivity.PREFS);
            prefs.reload();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "prefs init failed: " + t);
        }
        hookHdrDefault(lpparam.classLoader);
        hookJpegQuality(lpparam.classLoader);
    }

    private boolean hdrOffOnStart() {
        try {
            if (prefs != null) {
                prefs.reload();
                return prefs.getBoolean(MainActivity.KEY_HDR_OFF, MainActivity.DEF_HDR_OFF);
            }
        } catch (Throwable ignored) {
        }
        return MainActivity.DEF_HDR_OFF;
    }

    private int jpegQuality() {
        try {
            if (prefs != null) {
                prefs.reload();
                return prefs.getInt(MainActivity.KEY_JPEG_QUALITY, MainActivity.DEF_JPEG_QUALITY);
            }
        } catch (Throwable ignored) {
        }
        return MainActivity.DEF_JPEG_QUALITY;
    }

    private void hookHdrDefault(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.camera.common.config.CameraSettingsConfig",
                    cl,
                    "getOptionKeyDefaultValue",
                    String.class,
                    boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args != null && param.args.length > 0
                                        && HDR_KEY.equals(param.args[0])
                                        && hdrOffOnStart()) {
                                    param.setResult("off");
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            XposedBridge.log(TAG + "HDR default hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "HDR default hook failed: " + t);
        }
    }

    private void hookJpegQuality(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.oplus.camera.configure.CameraConfig",
                    cl,
                    "j",
                    int.class,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args != null && param.args.length > 1
                                        && JPEG_QUALITY_KEY.equals(param.args[1])) {
                                    int q = jpegQuality();
                                    if (q >= 1 && q <= 100) {
                                        param.setResult(q);
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            XposedBridge.log(TAG + "JPEG quality hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "JPEG quality hook failed: " + t);
        }
    }
}
