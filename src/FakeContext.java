package local.teamsnote;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Process;

/** A Context that identifies the process as com.android.shell (UID 2000). */
@SuppressLint({"PrivateApi", "BlockedPrivateApi"})
final class FakeContext extends ContextWrapper {
    static final String PACKAGE_NAME = "com.android.shell";
    private static final FakeContext INSTANCE = new FakeContext();

    private FakeContext() {
        super(Workarounds.getSystemContext());
    }

    static FakeContext get() {
        return INSTANCE;
    }

    @Override
    public String getPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public String getOpPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public AttributionSource getAttributionSource() {
        return new AttributionSource.Builder(Process.SHELL_UID)
                .setPackageName(PACKAGE_NAME)
                .build();
    }

    @Override
    public int getDeviceId() {
        return Context.DEVICE_ID_DEFAULT;
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public Context createPackageContext(String packageName, int flags) {
        return this;
    }
}
