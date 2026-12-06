package mynorant.kg.se;

import android.app.Application;

import androidx.annotation.NonNull;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Module Application entry point registering the libxposed service listener once per process.
 */
public final class KgSeApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override
            public void onServiceBind(@NonNull XposedService service) {
                XposedBridgeState.onBind(service);
            }

            @Override
            public void onServiceDied(@NonNull XposedService service) {
                XposedBridgeState.onDied(service);
            }
        });
    }
}
