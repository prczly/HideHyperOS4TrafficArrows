package com.zyn.hidehyperostrafficarrows;

import android.content.res.Resources;
import android.view.View;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

public final class MainModule extends XposedModule {
    private static final String TAG = "HideTrafficArrows";
    private static final String TARGET_PACKAGE = "com.android.systemui";
    private static final String DATA_ACTIVITY_MODEL =
            "com.android.systemui.statusbar.pipeline.shared.data.model.DataActivityModel";

    // Xiaomi HyperOS4 Beta SystemUI resource ID name observed in the uploaded APK.
    private static final String MOBILE_INOUT_VIEW_ID_NAME = "mobile_left_mobile_inout";

    private volatile int cachedMobileInOutId = View.NO_ID;
    private volatile boolean loggedMobileViewFound = false;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        log(4, TAG, "Loaded: API=" + getApiVersion()
                + ", framework=" + getFrameworkName()
                + " " + getFrameworkVersion());
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName()) || !param.isFirstPackage()) {
            return;
        }

        // 1) Keep the already-confirmed Wi-Fi solution.
        hookDataActivityModel(param);

        // 2) HyperOS4 mobile traffic arrows use a Xiaomi-specific View:
        //    @id/mobile_left_mobile_inout
        //    Force only this View to GONE whenever SystemUI tries to change its visibility.
        hookMobileInOutView();
    }

    private void hookDataActivityModel(XposedModuleInterface.PackageLoadedParam param) {
        try {
            Class<?> clazz = Class.forName(
                    DATA_ACTIVITY_MODEL, false, param.getDefaultClassLoader());

            int count = 0;
            for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
                Class<?>[] types = ctor.getParameterTypes();
                if (types.length == 2
                        && types[0] == boolean.class
                        && types[1] == boolean.class) {
                    ctor.setAccessible(true);

                    hook(ctor)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain ->
                                    chain.proceed(new Object[]{false, false}));

                    count++;
                }
            }

            log(4, TAG, "Wi-Fi DataActivityModel hooks installed: " + count);
        } catch (Throwable t) {
            log(6, TAG, "Wi-Fi hook initialization failed; skipped.", t);
        }
    }

    private void hookMobileInOutView() {
        try {
            Method setVisibility = View.class.getDeclaredMethod("setVisibility", int.class);

            hook(setVisibility)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object thisObject = chain.getThisObject();

                        if (thisObject instanceof View) {
                            View view = (View) thisObject;
                            int id = view.getId();

                            boolean target = false;

                            if (cachedMobileInOutId != View.NO_ID && id == cachedMobileInOutId) {
                                target = true;
                            } else if (id != View.NO_ID) {
                                try {
                                    Resources res = view.getResources();
                                    String entryName = res.getResourceEntryName(id);

                                    if (MOBILE_INOUT_VIEW_ID_NAME.equals(entryName)) {
                                        cachedMobileInOutId = id;
                                        target = true;

                                        if (!loggedMobileViewFound) {
                                            loggedMobileViewFound = true;
                                            log(4, TAG,
                                                    "Found HyperOS mobile traffic arrow View: "
                                                            + entryName
                                                            + " (0x"
                                                            + Integer.toHexString(id)
                                                            + ")");
                                        }
                                    }
                                } catch (Resources.NotFoundException ignored) {
                                    // Not an app resource ID; ignore.
                                } catch (Throwable ignored) {
                                    // Never allow resource-name lookup to affect SystemUI.
                                }
                            }

                            if (target) {
                                // GONE = no drawing and no layout space.
                                return chain.proceed(new Object[]{View.GONE});
                            }
                        }

                        return chain.proceed();
                    });

            log(4, TAG, "Mobile in/out View visibility hook installed.");
        } catch (Throwable t) {
            log(6, TAG, "Mobile View hook initialization failed; skipped.", t);
        }
    }
}
