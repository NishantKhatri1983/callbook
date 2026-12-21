package local.teamsnote;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Creates a minimal ActivityThread / fake application environment for code
 * started with `app_process` under the ADB shell UID.
 */
final class Workarounds {
    private static final Class<?> ACTIVITY_THREAD_CLASS;
    private static final Object ACTIVITY_THREAD;

    static {
        try {
            if (android.os.Looper.myLooper() == null) {
                android.os.Looper.prepareMainLooper();
            }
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
        } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
        }
    }

    private Workarounds() {
    }

    static void apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                Class<?> controllerClass = Class.forName("android.app.ConfigurationController");
                Class<?> internalClass = Class.forName("android.app.ActivityThreadInternal");
                Constructor<?> constructor = controllerClass.getDeclaredConstructor(internalClass);
                constructor.setAccessible(true);
                Object controller = constructor.newInstance(ACTIVITY_THREAD);
                Field field = ACTIVITY_THREAD_CLASS.getDeclaredField("mConfigurationController");
                field.setAccessible(true);
                field.set(ACTIVITY_THREAD, controller);
            } catch (Throwable ignored) {
            }
        }

        if (!"ONYX".equalsIgnoreCase(Build.BRAND)) {
            try {
                Class<?> appBindDataClass = Class.forName("android.app.ActivityThread$AppBindData");
                Constructor<?> constructor = appBindDataClass.getDeclaredConstructor();
                constructor.setAccessible(true);
                Object appBindData = constructor.newInstance();

                ApplicationInfo appInfo = new ApplicationInfo();
                appInfo.packageName = FakeContext.PACKAGE_NAME;

                Field appInfoField = appBindDataClass.getDeclaredField("appInfo");
                appInfoField.setAccessible(true);
                appInfoField.set(appBindData, appInfo);

                Field bound = ACTIVITY_THREAD_CLASS.getDeclaredField("mBoundApplication");
                bound.setAccessible(true);
                bound.set(ACTIVITY_THREAD, appBindData);
            } catch (Throwable ignored) {
            }
        }

        try {
            Application app = Instrumentation.newApplication(Application.class, FakeContext.get());
            Field field = ACTIVITY_THREAD_CLASS.getDeclaredField("mInitialApplication");
            field.setAccessible(true);
            field.set(ACTIVITY_THREAD, app);
        } catch (Throwable ignored) {
        }
    }

    static Context getSystemContext() {
        try {
            Method method = ACTIVITY_THREAD_CLASS.getDeclaredMethod("getSystemContext");
            method.setAccessible(true);
            return (Context) method.invoke(ACTIVITY_THREAD);
        } catch (Throwable t) {
            return null;
        }
    }
}
