// From scrcpy (https://github.com/Genymobile/scrcpy), server/.../Workarounds.java.
// Copyright (C) 2018 Genymobile, Copyright (C) 2018-2026 Romain Vimont. Apache License 2.0.
// Changed: audio code removed, failures go to stderr.
package sh.omp.helper.server;

import android.annotation.SuppressLint;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Gives an app_process program enough of an ActivityThread to use framework classes. */
@SuppressLint("PrivateApi,BlockedPrivateApi,SoonBlockedPrivateApi,DiscouragedPrivateApi")
final class Workarounds {

    private static final Class<?> ACTIVITY_THREAD_CLASS;
    private static final Object ACTIVITY_THREAD;

    static {
        try {
            ACTIVITY_THREAD_CLASS = Class.forName("android.app.ActivityThread");
            Constructor<?> constructor = ACTIVITY_THREAD_CLASS.getDeclaredConstructor();
            constructor.setAccessible(true);
            ACTIVITY_THREAD = constructor.newInstance();

            Field current = ACTIVITY_THREAD_CLASS.getDeclaredField("sCurrentActivityThread");
            current.setAccessible(true);
            current.set(null, ACTIVITY_THREAD);

            Field systemThread = ACTIVITY_THREAD_CLASS.getDeclaredField("mSystemThread");
            systemThread.setAccessible(true);
            systemThread.setBoolean(ACTIVITY_THREAD, true);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    static void apply() {
        if (Build.VERSION.SDK_INT >= 31) {
            // Samsung reads the configuration from the current ActivityThread when asked for display info.
            // https://github.com/Genymobile/scrcpy/issues/4467
            fillConfigurationController();
        }
        // https://github.com/Genymobile/scrcpy/issues/5182
        if (!Build.BRAND.equalsIgnoreCase("ONYX")) {
            fillAppInfo();
        }
        fillAppContext();
    }

    private static void fillAppInfo() {
        try {
            Class<?> appBindDataClass = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> constructor = appBindDataClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object appBindData = constructor.newInstance();

            ApplicationInfo applicationInfo = new ApplicationInfo();
            applicationInfo.packageName = FakeContext.PACKAGE_NAME;

            Field appInfo = appBindDataClass.getDeclaredField("appInfo");
            appInfo.setAccessible(true);
            appInfo.set(appBindData, applicationInfo);

            Field boundApplication = ACTIVITY_THREAD_CLASS.getDeclaredField("mBoundApplication");
            boundApplication.setAccessible(true);
            boundApplication.set(ACTIVITY_THREAD, appBindData);
        } catch (Throwable t) {
            System.err.println("Could not fill app info: " + t);
        }
    }

    private static void fillAppContext() {
        try {
            Application app = Instrumentation.newApplication(Application.class, FakeContext.get());
            Field initialApplication = ACTIVITY_THREAD_CLASS.getDeclaredField("mInitialApplication");
            initialApplication.setAccessible(true);
            initialApplication.set(ACTIVITY_THREAD, app);
        } catch (Throwable t) {
            System.err.println("Could not fill app context: " + t);
        }
    }

    private static void fillConfigurationController() {
        try {
            Class<?> controllerClass = Class.forName("android.app.ConfigurationController");
            Class<?> internalClass = Class.forName("android.app.ActivityThreadInternal");
            Constructor<?> constructor = controllerClass.getDeclaredConstructor(internalClass);
            constructor.setAccessible(true);
            Object controller = constructor.newInstance(ACTIVITY_THREAD);
            Field field = ACTIVITY_THREAD_CLASS.getDeclaredField("mConfigurationController");
            field.setAccessible(true);
            field.set(ACTIVITY_THREAD, controller);
        } catch (Throwable t) {
            System.err.println("Could not fill configuration: " + t);
        }
    }

    static Context getSystemContext() {
        try {
            Method method = ACTIVITY_THREAD_CLASS.getDeclaredMethod("getSystemContext");
            return (Context) method.invoke(ACTIVITY_THREAD);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
