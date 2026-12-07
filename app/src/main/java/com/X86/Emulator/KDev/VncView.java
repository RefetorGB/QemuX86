package com.X86.Emulator.KDev;

import android.content.Context;
import android.graphics.*;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.*;
import android.view.inputmethod.*;

/** Экран гостя: рисует кадр, передаёт касания и клавиши. */
public class VncView extends View {
    final Object lock = new Object();
    Bitmap bmp;
    VncClient client;
    final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    float scale = 1, ox, oy;
    int buttons;
    boolean ignore;

    public VncView(Context c) { this(c, null); }

    public VncView(Context c, AttributeSet a) {
        super(c, a);
        setFocusable(true);
        setFocusableInTouchMode(true);
    }

    void setSize(int w, int h) {
        synchronized (lock) { bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }
        postInvalidate();
    }

    void blit(int x, int y, int w, int h, int[] px) {
        synchronized (lock) {
            if (bmp == null || x < 0 || y < 0 || x + w > bmp.getWidth() || y + h > bmp.getHeight()) return;
            bmp.setPixels(px, 0, w, x, y, w, h);
        }
        postInvalidate();
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(Color.BLACK);
        synchronized (lock) {
            if (bmp == null) return;
            scale = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
            ox = (getWidth() - bmp.getWidth() * scale) / 2;
            oy = (getHeight() - bmp.getHeight() * scale) / 2;
            c.save();
            c.translate(ox, oy);
            c.scale(scale, scale);
            c.drawBitmap(bmp, 0, 0, paint);
            c.restore();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (client == null || bmp == null) return true;
        int x = Math.max(0, Math.min(bmp.getWidth() - 1, (int) ((e.getX() - ox) / scale)));
        int y = Math.max(0, Math.min(bmp.getHeight() - 1, (int) ((e.getY() - oy) / scale)));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: ignore = false; buttons = 1; client.pointer(1, x, y); break;
            case MotionEvent.ACTION_MOVE: if (!ignore) client.pointer(buttons, x, y); break;
            case MotionEvent.ACTION_POINTER_DOWN:   // второй палец = правый клик
                if (!ignore) {
                    client.pointer(0, x, y);
                    client.pointer(4, x, y);
                    client.pointer(0, x, y);
                    buttons = 0; ignore = true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!ignore) client.pointer(0, x, y);
                buttons = 0; ignore = false; break;
        }
        return true;
    }

    @Override public boolean onCheckIsTextEditor() { return true; }

    @Override public InputConnection onCreateInputConnection(EditorInfo o) {
        o.inputType = InputType.TYPE_NULL;
        o.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_NONE;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence t, int p) {
                for (int i = 0; i < t.length(); ) {
                    int cp = Character.codePointAt(t, i);
                    i += Character.charCount(cp);
                    if (client != null) client.tap(cp == '\n' ? 0xff0d : (cp < 0x100 ? cp : 0x01000000 | cp));
                }
                return true;
            }
            @Override public boolean deleteSurroundingText(int a, int b) {
                if (client != null) for (int i = 0; i < Math.max(1, a); i++) client.tap(0xff08);
                return true;
            }
        };
    }

    @Override public boolean onKeyDown(int code, KeyEvent ev) { return send(code, ev, true) || super.onKeyDown(code, ev); }
    @Override public boolean onKeyUp(int code, KeyEvent ev) { return send(code, ev, false) || super.onKeyUp(code, ev); }

    boolean send(int code, KeyEvent ev, boolean down) {
        if (client == null || code == KeyEvent.KEYCODE_BACK) return false;
        int sym = keysym(code, ev);
        if (sym == 0) return false;
        client.key(sym, down);
        return true;
    }

    static int keysym(int code, KeyEvent ev) {
        switch (code) {
            case KeyEvent.KEYCODE_ENTER: return 0xff0d;
            case KeyEvent.KEYCODE_DEL: return 0xff08;
            case KeyEvent.KEYCODE_TAB: return 0xff09;
            case KeyEvent.KEYCODE_ESCAPE: return 0xff1b;
            case KeyEvent.KEYCODE_FORWARD_DEL: return 0xffff;
            case KeyEvent.KEYCODE_INSERT: return 0xff63;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0xff51;
            case KeyEvent.KEYCODE_DPAD_UP: return 0xff52;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0xff53;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0xff54;
            case KeyEvent.KEYCODE_MOVE_HOME: return 0xff50;
            case KeyEvent.KEYCODE_MOVE_END: return 0xff57;
            case KeyEvent.KEYCODE_PAGE_UP: return 0xff55;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 0xff56;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 0xffe1;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 0xffe2;
            case KeyEvent.KEYCODE_CTRL_LEFT: return 0xffe3;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 0xffe4;
            case KeyEvent.KEYCODE_ALT_LEFT: return 0xffe9;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 0xffea;
            case KeyEvent.KEYCODE_META_LEFT: return 0xffeb;
        }
        if (code >= KeyEvent.KEYCODE_F1 && code <= KeyEvent.KEYCODE_F12) return 0xffbe + code - KeyEvent.KEYCODE_F1;
        int u = ev.getUnicodeChar(ev.getMetaState() & ~(KeyEvent.META_CTRL_MASK | KeyEvent.META_ALT_MASK));
        if (u <= 0 || (u & KeyCharacterMap.COMBINING_ACCENT) != 0) return 0;
        return u < 0x100 ? u : 0x01000000 | u;
    }
}
