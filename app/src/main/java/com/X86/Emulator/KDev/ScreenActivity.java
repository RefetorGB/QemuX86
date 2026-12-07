package com.X86.Emulator.KDev;

import android.os.Bundle;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;

public class ScreenActivity extends AppCompatActivity {
    VncView vv;
    VncClient vc;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_screen);
        vv = findViewById(R.id.vnc);
        TextView st = findViewById(R.id.status);
        View bar = findViewById(R.id.bar);

        vc = new VncClient(vv, s -> runOnUiThread(() -> {
            st.setText(s);
            st.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        }));
        vv.client = vc;

        findViewById(R.id.toggle).setOnClickListener(v ->
                bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        findViewById(R.id.kbd).setOnClickListener(v -> {
            vv.requestFocus();
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(vv, 0);
        });
        findViewById(R.id.cad).setOnClickListener(v -> {
            vc.key(0xffe3, true); vc.key(0xffe9, true); vc.key(0xffff, true);
            vc.key(0xffff, false); vc.key(0xffe9, false); vc.key(0xffe3, false);
        });
        findViewById(R.id.esc).setOnClickListener(v -> vc.tap(0xff1b));
        findViewById(R.id.win).setOnClickListener(v -> vc.tap(0xffeb));

        vv.requestFocus();
        vc.start();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (vc != null) vc.close();
    }
}
