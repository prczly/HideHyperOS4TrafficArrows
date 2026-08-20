package com.zyn.hidehyperostrafficarrows;

import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

public final class MainModule extends XposedModule {
    private static final String TAG = "HideTrafficArrows132";
    private static final String TARGET_PACKAGE = "com.android.systemui";
    private static final String DATA_ACTIVITY_MODEL =
            "com.android.systemui.statusbar.pipeline.shared.data.model.DataActivityModel";
    private static final String MOBILE_VM =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiCellularIconVM";
    private static final String WIFI_VM =
            "com.android.systemui.statusbar.pipeline.wifi.ui.viewmodel.WifiViewModelInject";
    private static final String MOBILE_BINDER =
            "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MiuiMobileIconBinder";
    private static final String WIFI_BINDER =
            "com.android.systemui.statusbar.pipeline.wifi.ui.binder.MiuiWifiViewBinder";

    private final Set<String> loggedSemanticViews = ConcurrentHashMap.newKeySet();
    private final Set<String> loggedBlockedDrawables = ConcurrentHashMap.newKeySet();
    private final Set<String> loggedPipelineMethods = ConcurrentHashMap.newKeySet();
    private final Set<String> loggedLayoutViews = ConcurrentHashMap.newKeySet();
    private final Set<String> loggedVisibilityStates = ConcurrentHashMap.newKeySet();
    private volatile int dataActivityCtorCalls = 0;
    private volatile int mobileGroupDumpCount = 0;
    private volatile int falseFlowCollectCalls = 0;


    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        log(4, TAG, "Experimental module loaded. API=" + getApiVersion()
                + ", framework=" + getFrameworkName() + " " + getFrameworkVersion());
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName()) || !param.isFirstPackage()) return;

        log(4, TAG, "SystemUI loaded; installing 1.3.2 pre-bind semantic mobile-arrow suppression.");

        // Existing upstream AOSP activity-state fallback.
        hookDataActivityModel(param);

        // Xiaomi HyperOS 4 pipeline discovery + safe upstream mobile Flow override.
        hookXiaomiPipelineDiscovery(param);
        hookMobileInOutVisibleFlow(param);

        // Stable fallback for Xiaomi rebinds after Wi-Fi/mobile switching.
        // Match resource names, not device-specific numeric IDs.
        hookSemanticMobileArrowSuppression();

        // Diagnostic only: observe actual status-bar geometry after Xiaomi finishes layout.
        hookLayoutDiagnostics();
        hookArrowDrawableDiagnostics();

        // 1.2.3 deliberately avoids generic View/drawable hiding here.
        // Those fallbacks can leave/collapse Xiaomi layout slots inconsistently and disturb icon spacing.
        // Let SystemUI render its native "no activity" layout from the upstream state instead.
    }


    private void hookSemanticMobileArrowSuppression() {
        try {
            Method setImageResource = ImageView.class.getDeclaredMethod("setImageResource", int.class);
            hook(setImageResource)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (!(obj instanceof ImageView)) return chain.proceed();

                        ImageView view = (ImageView) obj;
                        Object arg = chain.getArg(0);
                        int resId = arg instanceof Integer ? (Integer) arg : 0;
                        String resName = safeResourceName(view.getResources(), resId);

                        if (isSemanticMobileArrowResource(resName)) {
                            // Block BEFORE ImageView receives the resource.
                            // This survives Xiaomi rebinds and does not depend on alpha/visibility.
                            log(4, TAG, "Blocked mobile arrow before bind: "
                                    + resName + ", view=" + safeEntryName(view));
                            // libxposed API 102 Chain arguments are immutable.
                            // Proceed with a replacement argument array instead.
                            return chain.proceed(new Object[]{0});
                        }
                        return chain.proceed();
                    });

            log(4, TAG, "Pre-bind semantic mobile-arrow resource hook installed.");
        } catch (Throwable t) {
            log(6, TAG, "Pre-bind semantic mobile-arrow resource hook failed.", t);
        }
    }

    private boolean isSemanticMobileArrowResource(String resName) {
        if (resName == null) return false;
        String s = resName.toLowerCase();
        return s.contains("drawable/stat_sys_signal_data_left")
                || s.contains("drawable/stat_sys_signal_inout_left");
    }

    private void hookLayoutDiagnostics() {
        try {
            Method layout = View.class.getDeclaredMethod(
                    "layout", int.class, int.class, int.class, int.class);
            hook(layout)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        Object result = chain.proceed();
                        if (!(obj instanceof View)) return result;

                        View view = (View) obj;
                        String name = safeEntryName(view);
                        if (!isLayoutDiagnosticTarget(name)) return result;
                        if (view.getWidth() <= 0 && view.getHeight() <= 0) return result;

                        String key = name + "@" + System.identityHashCode(view);
                        if (loggedLayoutViews.add(key)) {
                            log(4, TAG, "TRACE " + describeGeometry(view, name)
                                    + "\n  parent[1]=" + describeParent(view, 1)
                                    + "\n  parent[2]=" + describeParent(view, 2)
                                    + "\n  parent[3]=" + describeParent(view, 3));
                        }
                        if ("mobile_group".equals(name) && view instanceof ViewGroup
                                && mobileGroupDumpCount < 20) {
                            mobileGroupDumpCount++;
                            log(4, TAG, "TRACE  #" + mobileGroupDumpCount
                                    + "\n" + dumpChildren((ViewGroup) view, "  ", 2));
                        }
                        return result;
                    });

            Method setVisibility = View.class.getDeclaredMethod("setVisibility", int.class);
            hook(setVisibility)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (!(obj instanceof View)) return chain.proceed();
                        View view = (View) obj;
                        String name = safeEntryName(view);
                        if (!isLayoutDiagnosticTarget(name)) return chain.proceed();

                        Object result = chain.proceed();
                        String key = name + "@" + System.identityHashCode(view)
                                + "#vis=" + view.getVisibility();
                        if (loggedVisibilityStates.add(key)) {
                            log(4, TAG, "TRACE " + describeGeometry(view, name)
                                    + "\n  parent[1]=" + describeParent(view, 1)
                                    + "\n  parent[2]=" + describeParent(view, 2));
                        }
                        return result;
                    });

            log(4, TAG, "Layout diagnostic hooks installed.");
        } catch (Throwable t) {
            log(6, TAG, "Layout diagnostic hook failed.", t);
        }
    }

    private void hookArrowDrawableDiagnostics() {
        try {
            Method setImageResource = ImageView.class.getDeclaredMethod("setImageResource", int.class);
            hook(setImageResource)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (!(obj instanceof ImageView)) return chain.proceed();
                        ImageView view = (ImageView) obj;
                        String name = safeEntryName(view);
                        if (!isArrowDiagnosticTarget(name)) return chain.proceed();

                        Object arg = chain.getArg(0);
                        int resId = arg instanceof Integer ? (Integer) arg : 0;
                        String resName = safeResourceName(view.getResources(), resId);
                        log(4, TAG, "TRACE  name=" + name
                                + ", resId=" + formatResId(resId)
                                + ", resource=" + resName
                                + ", " + describeGeometry(view, name));
                        Object result = chain.proceed();
                        log(4, TAG, "TRACE  name=" + name
                                + ", drawable=" + describeDrawable(view.getDrawable())
                                + ", " + describeGeometry(view, name));
                        return result;
                    });

            Method setImageDrawable = ImageView.class.getDeclaredMethod(
                    "setImageDrawable", Drawable.class);
            hook(setImageDrawable)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (!(obj instanceof ImageView)) return chain.proceed();
                        ImageView view = (ImageView) obj;
                        String name = safeEntryName(view);
                        if (!isArrowDiagnosticTarget(name)) return chain.proceed();

                        Object arg = chain.getArg(0);
                        Drawable drawable = arg instanceof Drawable ? (Drawable) arg : null;
                        log(4, TAG, "ARROW setImageDrawable BEFORE name=" + name
                                + ", drawable=" + describeDrawable(drawable)
                                + ", " + describeGeometry(view, name));
                        Object result = chain.proceed();
                        log(4, TAG, "ARROW setImageDrawable AFTER name=" + name
                                + ", drawable=" + describeDrawable(view.getDrawable())
                                + ", " + describeGeometry(view, name));
                        return result;
                    });

            log(4, TAG, "Arrow drawable diagnostic hooks installed.");
        } catch (Throwable t) {
            log(6, TAG, "Arrow drawable diagnostic hook failed.", t);
        }
    }

    private boolean isArrowDiagnosticTarget(String name) {
        if (name == null) return false;
        String s = name.toLowerCase();
        return "mobile_left_mobile_inout".equals(s)
                || "wifi_activity".equals(s)
                || s.contains("inout");
    }

    private String describeDrawable(Drawable drawable) {
        if (drawable == null) return "null";
        return drawable.getClass().getName()
                + "{intrinsic=" + drawable.getIntrinsicWidth()
                + "x" + drawable.getIntrinsicHeight()
                + ",bounds=" + drawable.getBounds().toShortString() + "}";
    }

    private String dumpChildren(ViewGroup group, String indent, int depth) {
        StringBuilder out = new StringBuilder();
        int count = group.getChildCount();
        out.append(indent).append("group=").append(safeEntryName(group))
                .append(" class=").append(group.getClass().getName())
                .append(" width=").append(group.getWidth())
                .append(" childCount=").append(count);
        for (int i = 0; i < count; i++) {
            View child = group.getChildAt(i);
            String name = safeEntryName(child);
            out.append("\\n").append(indent).append("child[").append(i).append("] ")
                    .append(describeGeometry(child, name));
            if (depth > 1 && child instanceof ViewGroup) {
                out.append("\\n").append(dumpChildren((ViewGroup) child, indent + "  ", depth - 1));
            }
        }
        return out.toString();
    }

    private boolean isLayoutDiagnosticTarget(String name) {
        if (name == null) return false;
        String s = name.toLowerCase();
        return "wifi_signal".equals(s)
                || "wifi_activity".equals(s)
                || "wifi_group".equals(s)
                || "wifi_combo".equals(s)
                || "mobile_signal".equals(s)
                || "mobile_group".equals(s)
                || "mobile_left_mobile_inout".equals(s)
                || "inout_container".equals(s)
                || s.contains("inout");
    }

    private String describeGeometry(View view, String name) {
        return "name=" + name
                + ", class=" + view.getClass().getName()
                + ", id=" + formatViewId(view)
                + ", vis=" + visibilityName(view.getVisibility())
                + "(" + view.getVisibility() + ")"
                + ", left=" + view.getLeft()
                + ", top=" + view.getTop()
                + ", right=" + view.getRight()
                + ", bottom=" + view.getBottom()
                + ", width=" + view.getWidth()
                + ", height=" + view.getHeight()
                + ", x=" + view.getX()
                + ", y=" + view.getY()
                + ", tx=" + view.getTranslationX()
                + ", ty=" + view.getTranslationY()
                + ", alpha=" + view.getAlpha()
                + ", padding=" + view.getPaddingLeft() + "/" + view.getPaddingTop()
                + "/" + view.getPaddingRight() + "/" + view.getPaddingBottom()
                + ", layoutParams=" + describeLayoutParams(view.getLayoutParams());
    }

    private String describeParent(View child, int depth) {
        ViewParent parent = child.getParent();
        for (int i = 1; i < depth && parent instanceof View; i++) {
            parent = ((View) parent).getParent();
        }
        if (!(parent instanceof View)) {
            return parent == null ? "null" : parent.getClass().getName();
        }
        View view = (View) parent;
        return "name=" + safeEntryName(view)
                + ", class=" + view.getClass().getName()
                + ", id=" + formatViewId(view)
                + ", vis=" + visibilityName(view.getVisibility())
                + "(" + view.getVisibility() + ")"
                + ", left=" + view.getLeft()
                + ", right=" + view.getRight()
                + ", width=" + view.getWidth()
                + ", x=" + view.getX()
                + ", paddingL/R=" + view.getPaddingLeft() + "/" + view.getPaddingRight()
                + ", layoutParams=" + describeLayoutParams(view.getLayoutParams());
    }

    private String describeLayoutParams(ViewGroup.LayoutParams lp) {
        if (lp == null) return "null";
        String base = lp.getClass().getSimpleName()
                + "{w=" + lp.width + ",h=" + lp.height;
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            base += ",mL=" + mlp.leftMargin
                    + ",mR=" + mlp.rightMargin
                    + ",mStart=" + mlp.getMarginStart()
                    + ",mEnd=" + mlp.getMarginEnd();
        }
        return base + "}";
    }

    private String formatViewId(View view) {
        int id = view.getId();
        return id == View.NO_ID ? "NO_ID" : "0x" + Integer.toHexString(id);
    }

    private String visibilityName(int visibility) {
        if (visibility == View.VISIBLE) return "VISIBLE";
        if (visibility == View.INVISIBLE) return "INVISIBLE";
        if (visibility == View.GONE) return "GONE";
        return "UNKNOWN";
    }

    private void hookMobileInOutVisibleFlow(XposedModuleInterface.PackageLoadedParam param) {
        try {
            ClassLoader cl = param.getDefaultClassLoader();
            Class<?> clazz = Class.forName(MOBILE_VM, false, cl);
            int count = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                if (!"getInOutVisible".equals(method.getName()) || method.getParameterCount() != 0) continue;
                Class<?> returnType = method.getReturnType();
                if (!returnType.isInterface() || !"kotlinx.coroutines.flow.Flow".equals(returnType.getName())) {
                    log(4, TAG, "Skip upstream Flow override: unexpected return type " + returnType.getName());
                    continue;
                }
                method.setAccessible(true);
                Object falseFlow = createConstantFlow(returnType, Boolean.FALSE);
                hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            // Preserve method invocation semantics but replace the Flow object with
                            // a type-correct Flow that only emits false.
                            chain.proceed();
                            return falseFlow;
                        });
                count++;
            }
            log(4, TAG, "MiuiCellularIconVM getInOutVisible Flow override hooks installed: " + count);
        } catch (Throwable t) {
            log(6, TAG, "Mobile upstream Flow override failed.", t);
        }
    }

    private Object createConstantFlow(Class<?> flowInterface, Object constantValue) {
        ClassLoader loader = flowInterface.getClassLoader();
        if (loader == null) loader = MainModule.class.getClassLoader();
        return Proxy.newProxyInstance(loader, new Class<?>[]{flowInterface}, (proxy, method, args) -> {
            String name = method.getName();
            if ("collect".equals(name) && args != null && args.length >= 2 && args[0] != null) {
                int n = ++falseFlowCollectCalls;
                if (n <= 20 || n % 100 == 0) {
                    log(4, TAG, "Constant false Flow collected #" + n);
                }
                Object collector = args[0];
                Object continuation = args[1];
                Method emit = findEmitMethod(collector.getClass());
                if (emit == null) {
                    throw new NoSuchMethodException("FlowCollector.emit(Object, Continuation)");
                }
                emit.setAccessible(true);
                return emit.invoke(collector, constantValue, continuation);
            }
            if ("toString".equals(name)) return "ConstantFlow(" + constantValue + ")";
            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
            if ("equals".equals(name)) return proxy == (args == null ? null : args[0]);
            return null;
        });
    }

    private Method findEmitMethod(Class<?> clazz) {
        Class<?> current = clazz;
        while (current != null) {
            for (Method m : current.getDeclaredMethods()) {
                if ("emit".equals(m.getName()) && m.getParameterCount() == 2) return m;
            }
            for (Class<?> iface : current.getInterfaces()) {
                for (Method m : iface.getMethods()) {
                    if ("emit".equals(m.getName()) && m.getParameterCount() == 2) return m;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private void hookDataActivityModel(XposedModuleInterface.PackageLoadedParam param) {
        try {
            Class<?> clazz = Class.forName(DATA_ACTIVITY_MODEL, false, param.getDefaultClassLoader());
            int count = 0;
            for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
                Class<?>[] types = ctor.getParameterTypes();
                if (types.length == 2 && types[0] == boolean.class && types[1] == boolean.class) {
                    ctor.setAccessible(true);
                    hook(ctor)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                int n = ++dataActivityCtorCalls;
                                if (n <= 20 || n % 100 == 0) {
                                    log(4, TAG, "DataActivityModel #" + n
                                            + " -> forcing (false,false)");
                                }
                                return chain.proceed(new Object[]{false, false});
                            });
                    count++;
                }
            }
            log(4, TAG, "DataActivityModel hooks installed: " + count);
        } catch (Throwable t) {
            log(6, TAG, "DataActivityModel hook failed.", t);
        }
    }

    private void hookXiaomiPipelineDiscovery(XposedModuleInterface.PackageLoadedParam param) {
        ClassLoader cl = param.getDefaultClassLoader();
        inspectAndHookClass(cl, MOBILE_VM,
                new String[]{"getInOutVisible", "getInOutResId"});
        inspectAndHookClass(cl, WIFI_VM,
                new String[]{"getWifiInoutLeft", "getWifiInOutFlow"});
        inspectAndHookClass(cl, MOBILE_BINDER, new String[]{"bind"});
        inspectAndHookClass(cl, WIFI_BINDER, new String[]{"bind", "setImageViewResId"});
    }

    private void inspectAndHookClass(ClassLoader cl, String className, String[] interestingNames) {
        try {
            Class<?> clazz = Class.forName(className, false, cl);
            log(4, TAG, "Pipeline class found: " + className);

            for (Method method : clazz.getDeclaredMethods()) {
                if (!matchesAny(method.getName(), interestingNames)) continue;
                method.setAccessible(true);

                String sig = className + "#" + method.getName()
                        + " -> " + method.getReturnType().getName();
                if (loggedPipelineMethods.add(sig)) {
                    log(4, TAG, "Pipeline method found: " + sig);
                }

                // Diagnostic only: log that the real Xiaomi pipeline is active.
                // Actual hiding is performed upstream (DataActivityModel / mobile visibility Flow),
                // so the binder can keep Xiaomi's native spacing behavior.
                hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            String callKey = "called:" + className + "#" + method.getName();
                            if (loggedPipelineMethods.add(callKey)) {
                                log(4, TAG, "Pipeline method invoked: "
                                        + className + "#" + method.getName());
                            }
                            return chain.proceed();
                        });
            }
        } catch (Throwable t) {
            log(4, TAG, "Pipeline class unavailable on this build: " + className);
        }
    }

    private boolean matchesAny(String name, String[] candidates) {
        for (String candidate : candidates) {
            if (candidate.equals(name)) return true;
        }
        return false;
    }

    private void hookSemanticInOutViews() {
        try {
            Method setVisibility = View.class.getDeclaredMethod("setVisibility", int.class);
            hook(setVisibility)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (obj instanceof View) {
                            View view = (View) obj;
                            String name = safeEntryName(view);
                            if (isTrafficArrowViewName(name)) {
                                String key = view.getClass().getName() + "#" + name;
                                if (loggedSemanticViews.add(key)) {
                                    log(4, TAG, "Blocking traffic-arrow View: " + describeView(view, name));
                                }
                                return chain.proceed(new Object[]{View.INVISIBLE});
                            }
                        }
                        return chain.proceed();
                    });
            log(4, TAG, "Semantic traffic-arrow View hook installed (INVISIBLE, spacing preserved).");
        } catch (Throwable t) {
            log(6, TAG, "Semantic View hook failed.", t);
        }
    }

    private void hookInOutDrawableAssignments() {
        try {
            Method setImageResource = ImageView.class.getDeclaredMethod("setImageResource", int.class);
            hook(setImageResource)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object obj = chain.getThisObject();
                        if (!(obj instanceof ImageView)) return chain.proceed();

                        ImageView view = (ImageView) obj;
                        Object arg0 = chain.getArg(0);
                        int resId = arg0 instanceof Integer ? (Integer) arg0 : 0;
                        String drawable = safeResourceName(view.getResources(), resId);

                        if (isTrafficArrowDrawableName(drawable)) {
                            String key = resId + "#" + drawable;
                            if (loggedBlockedDrawables.add(key)) {
                                log(4, TAG, "Blocking in/out drawable: view="
                                        + safeEntryName(view)
                                        + ", resId=" + formatResId(resId)
                                        + ", resource=" + drawable);
                            }
                            // 0 clears ImageView's resource. No hard-coded Xiaomi resource ID.
                            return chain.proceed(new Object[]{0});
                        }
                        return chain.proceed();
                    });
            log(4, TAG, "Semantic *_inout* drawable hook installed.");
        } catch (Throwable t) {
            log(6, TAG, "Drawable semantic hook failed.", t);
        }
    }

    private boolean isTrafficArrowViewName(String name) {
        if (name == null) return false;
        String s = name.toLowerCase();
        return s.contains("inout")
                || "wifi_activity".equals(s)
                || "mobile_left_mobile_inout".equals(s);
    }

    private boolean isTrafficArrowDrawableName(String fullName) {
        if (fullName == null) return false;
        String s = fullName.toLowerCase();
        // Limit the match to signal/network-style in/out resources to avoid unrelated app assets.
        return s.contains("inout")
                && (s.contains("signal") || s.contains("wifi") || s.contains("data")
                    || s.contains("network") || s.contains("status_bar"));
    }

    private String safeEntryName(View view) {
        try {
            int id = view.getId();
            if (id == View.NO_ID) return null;
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return null;
        }
    }

    private String safeResourceName(Resources resources, int resId) {
        if (resId == 0) return "0/no-resource";
        try {
            return resources.getResourceName(resId);
        } catch (Resources.NotFoundException e) {
            return "<not-found>";
        } catch (Throwable t) {
            return "<error:" + t.getClass().getSimpleName() + ">";
        }
    }

    private String formatResId(int resId) {
        return resId == 0 ? "0" : "0x" + Integer.toHexString(resId);
    }

    private String describeView(View view, String name) {
        String idHex = view.getId() == View.NO_ID
                ? "NO_ID" : "0x" + Integer.toHexString(view.getId());
        return "class=" + view.getClass().getName()
                + ", id=" + idHex
                + ", name=" + name
                + ", currentVisibility=" + view.getVisibility();
    }
}
