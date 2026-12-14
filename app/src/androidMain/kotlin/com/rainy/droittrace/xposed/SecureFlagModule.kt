package com.rainy.droittrace.xposed

import android.view.Window
import android.view.WindowManager
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Optional LSPosed module bundled in the same APK.
 *
 * Scope: select the app(s) you want to record in LSPosed Manager. Inside those
 * processes this removes application-level secure flags so MediaProjection can
 * capture the window instead of a black frame.
 *
 * It clears:
 *  - WindowManager.LayoutParams.FLAG_SECURE
 *  - SurfaceView.setSecure(true)
 *  - SurfaceControl.Builder / SurfaceControl.Transaction secure flags
 *
 * Limitations: hardware-backed DRM (Widevine L1), secure system surfaces and
 * anti-tamper/anti-capture logic inside an app can still prevent recording.
 */
class SecureFlagModule : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (!lpparam.isFirstApplication) return
        val packageName = lpparam.packageName
        if (packageName == "android" ||
            packageName == "com.android.systemui" ||
            packageName == "com.rainy.droittrace"
        ) {
            return
        }

        runCatching { hookWindows(lpparam.classLoader) }
            .onFailure { XposedBridge.log("DroidTrace: window hooks failed in $packageName: $it") }
        runCatching { hookSurfaces(lpparam.classLoader) }
            .onFailure { XposedBridge.log("DroidTrace: surface hooks failed in $packageName: $it") }
        XposedBridge.log("DroidTrace: secure-flag hooks installed in $packageName")
    }

    private fun hookWindows(classLoader: ClassLoader) {
        val flagsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val flags = param.args.getOrNull(0) as? Int ?: return
                if (flags and FLAG_SECURE != 0) {
                    param.args[0] = flags and FLAG_SECURE.inv()
                }
            }
        }
        val attributesHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                (param.args.getOrNull(0) as? WindowManager.LayoutParams)?.let(::clearSecure)
            }
        }
        val paramsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.args.forEach { argument ->
                    if (argument is WindowManager.LayoutParams) clearSecure(argument)
                }
            }
        }

        // Covers normal Activity/Dialog window flag changes.
        for (className in listOf("android.view.Window", "com.android.internal.policy.PhoneWindow")) {
            val windowClass = XposedHelpers.findClassIfExists(className, classLoader) ?: continue
            XposedBridge.hookAllMethods(windowClass, "setFlags", flagsHook)
            XposedBridge.hookAllMethods(windowClass, "addFlags", flagsHook)
            XposedBridge.hookAllMethods(windowClass, "setAttributes", attributesHook)
        }

        // Covers LayoutParams that were prepared before addView()/updateViewLayout().
        XposedHelpers.findClassIfExists("android.view.WindowManagerGlobal", classLoader)?.let { global ->
            XposedBridge.hookAllMethods(global, "addView", paramsHook)
            XposedBridge.hookAllMethods(global, "updateViewLayout", paramsHook)
        }

        // Last line of defence at the ViewRootImpl boundary.
        XposedHelpers.findClassIfExists("android.view.ViewRootImpl", classLoader)?.let { root ->
            XposedBridge.hookAllMethods(root, "setView", paramsHook)
            XposedBridge.hookAllMethods(root, "relayoutWindow", paramsHook)
        }
    }

    private fun hookSurfaces(classLoader: ClassLoader) {
        XposedHelpers.findClassIfExists("android.view.SurfaceView", classLoader)?.let { surfaceView ->
            XposedBridge.hookAllMethods(surfaceView, "setSecure", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.getOrNull(0) == true) param.args[0] = false
                }
            })
        }

        // SurfaceControl.Builder#setSecure(boolean) and Transaction#setSecure(SurfaceControl, boolean)
        for (className in listOf(
            "android.view.SurfaceControl\$Builder",
            "android.view.SurfaceControl\$Transaction",
        )) {
            val target = XposedHelpers.findClassIfExists(className, classLoader) ?: continue
            XposedBridge.hookAllMethods(target, "setSecure", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    param.args.forEachIndexed { index, argument ->
                        if (argument == true) param.args[index] = false
                    }
                }
            })
        }
    }

    private fun clearSecure(params: WindowManager.LayoutParams) {
        if (params.flags and FLAG_SECURE != 0) {
            params.flags = params.flags and FLAG_SECURE.inv()
        }
    }

    private companion object {
        const val FLAG_SECURE = WindowManager.LayoutParams.FLAG_SECURE
    }
}
