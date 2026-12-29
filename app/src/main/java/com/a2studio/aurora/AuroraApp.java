package com.a2studio.aurora;

import android.app.Application;
import android.content.Context;

public class AuroraApp extends Application {
    private static AuroraApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    public static Context ctx() {
        return instance;
    }
}
