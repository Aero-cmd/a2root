package com.a2studio.aeroroot;

import android.app.Application;
import android.content.Context;

public class AeroRootApp extends Application {
    private static AeroRootApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Ui.init(this);
    }

    public static Context ctx() {
        return instance;
    }
}
