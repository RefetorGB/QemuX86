package com.X86.Emulator.KDev;

import android.app.Application;
import com.google.android.material.color.DynamicColors;

public class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);   // Material You: цвета из обоев
    }
}
