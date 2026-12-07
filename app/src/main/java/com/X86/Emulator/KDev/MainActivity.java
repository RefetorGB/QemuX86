package com.X86.Emulator.KDev;

import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.*;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputLayout;
import java.io.*;
import java.lang.Process;
import java.net.URL;
import java.util.*;

public class MainActivity extends AppCompatActivity {
    static final String[] ARCHES = {"Windows 7+ / Linux x86_64 (q35)", "Windows ARM64 / Linux ARM64 (virt)",
            "Windows XP / 2003 / Vista x86_64 (pc, старый)"};
    // Модели процессоров для -cpu (первое слово до пробела = имя модели QEMU). Первый пункт: авто.
    static final String[] CPUS_X86 = {"Авто (по умолчанию)", "qemu64 (совместимый)", "core2duo (Core 2 Duo)",
            "Nehalem (Core i 1 пок.)", "SandyBridge (Core i 2 пок.)", "Haswell (Core i 4 пок.)",
            "Skylake-Client (Core i 6 пок.)", "max (все возможности TCG)"};
    static final String[] CPUS_ARM = {"Авто (по умолчанию)", "max (все возможности TCG)", "cortex-a53 (Cortex-A53)",
            "cortex-a57 (Cortex-A57)", "cortex-a72 (Cortex-A72)", "cortex-a76 (Cortex-A76)",
            "neoverse-n1 (Neoverse N1)", "neoverse-v1 (Neoverse V1)"};
    // CI подставляет сюда ваш репозиторий (user/repo); пока там заглушка, поле остаётся пустым
    static final String DEFAULT_REPO = "OWNER/REPO";
    EditText url, disk, iso, ram;
    // поля disk/iso объявлены выше: иначе javac ругается на «illegal forward reference»
    final ActivityResultLauncher<String[]> diskPick = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> picked(uri, disk));
    final ActivityResultLauncher<String[]> isoPick = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> picked(uri, iso));
    AutoCompleteTextView arch, cpu;
    CompoundButton uefi, tpm, sound;
    MaterialButton btnRun;
    LinearProgressIndicator progress;
    TextView log;
    Process proc, tpmProc;
    AudioPlayer audio;
    File audioFifo;
    File home;
    final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        home = new File(getFilesDir(), "qemu");
        if (Build.VERSION.SDK_INT >= 23)
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE",
                    "android.permission.WRITE_EXTERNAL_STORAGE"}, 1);

        url = findViewById(R.id.url);
        url.setText(getPreferences(MODE_PRIVATE).getString("url", DEFAULT_REPO.startsWith("OWNER") ? ""
                : "https://github.com/" + DEFAULT_REPO + "/releases/download/qemu-latest/qemu-android-arm64.tar.gz"));
        arch = findViewById(R.id.arch);
        arch.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, ARCHES));
        arch.setText(ARCHES[0], false);
        cpu = findViewById(R.id.cpu);
        updateCpus();
        arch.setOnItemClickListener((parent, v, pos, id) -> updateCpus());
        disk = findViewById(R.id.disk);
        iso = findViewById(R.id.iso);
        ram = findViewById(R.id.ram);
        ram.setText("2048");
        uefi = findViewById(R.id.uefi);
        tpm = findViewById(R.id.tpm);
        sound = findViewById(R.id.sound);
        progress = findViewById(R.id.progress);
        log = findViewById(R.id.log);
        btnRun = findViewById(R.id.run);

        findViewById(R.id.install).setOnClickListener(v -> install());
        findViewById(R.id.mkdisk).setOnClickListener(v -> {
            if (disk.getText().toString().trim().isEmpty()) disk.setText("/sdcard/win.qcow2");
            run(new String[]{bin("qemu-img"), "create", "-f", "qcow2", disk.getText().toString().trim(), "32G"});
        });
        TextInputLayout dl = findViewById(R.id.disk_layout), il = findViewById(R.id.iso_layout);
        dl.setEndIconOnClickListener(v -> diskPick.launch(new String[]{"*/*"}));
        il.setEndIconOnClickListener(v -> isoPick.launch(new String[]{"*/*"}));
        il.setEndIconOnLongClickListener(v -> { iso.setText(""); return true; });
        btnRun.setOnClickListener(v -> {
            if (proc != null) { proc.destroy(); if (tpmProc != null) tpmProc.destroy(); }
            else start();
        });
        findViewById(R.id.screen).setOnClickListener(v -> startActivity(new Intent(this, ScreenActivity.class)));
        findViewById(R.id.vnc).setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("vnc://127.0.0.1:5900"))); }
            catch (Exception e) { say("Нужен VNC-клиент (bVNC, RealVNC): адрес 127.0.0.1:5900"); }
        });
        refresh();
    }

    /** Ссылка на архив QEMU, введённая пользователем */
    String resolveLink() {
        String t = url.getText().toString().trim();
        if (!t.startsWith("http://") && !t.startsWith("https://")) {
            say("Вставьте прямую ссылку на архив QEMU (https://...tar.gz)");
            return null;
        }
        getPreferences(MODE_PRIVATE).edit().putString("url", t).apply();
        return t;
    }

    /** Результат выбора файла в проводнике -> настоящий путь (QEMU нужен путь, а не content://) */
    void picked(Uri uri, EditText target) {
        if (uri == null) return;
        String path = null;
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r")) {
            String p = android.system.Os.readlink("/proc/self/fd/" + pfd.getFd());
            if (p.startsWith("/") && !p.startsWith("/proc") && new File(p).canRead()) path = p;
        } catch (Exception ignored) { }
        if (path == null && "com.android.externalstorage.documents".equals(uri.getAuthority())) {
            String[] id = DocumentsContract.getDocumentId(uri).split(":", 2);
            String root = "primary".equals(id[0]) ? "/storage/emulated/0" : "/storage/" + id[0];
            File f = new File(root, id.length > 1 ? id[1] : "");
            if (f.canRead()) path = f.getAbsolutePath();
        }
        if (path == null) { say("Не удалось получить путь. Выберите файл из памяти телефона или SD-карты (не из облака)."); return; }
        target.setText(path);
        say("Выбран: " + path);
    }

    /** Список процессоров зависит от выбранной архитектуры (x86 или ARM) */
    void updateCpus() {
        String[] list = ARCHES[1].contentEquals(arch.getText()) ? CPUS_ARM : CPUS_X86;
        cpu.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, list));
        cpu.setText(list[0], false);
    }

    /** Выбранная модель процессора или null, если стоит «Авто» */
    String cpuModel() {
        String t = cpu.getText().toString().trim();
        if (t.isEmpty() || t.startsWith("Авто")) return null;
        return t.split(" ")[0];
    }

    void refresh() {
        boolean on = proc != null;
        btnRun.setText(on ? "Остановить" : "Запустить");
        btnRun.setIcon(getDrawable(on ? R.drawable.ic_stop : R.drawable.ic_play));
    }

    String bin(String n) { return new File(home, "bin/" + n).getAbsolutePath(); }

    void say(String s) { ui.post(() -> log.append(s + "\n")); }

    void install() {
        final String link = resolveLink();
        if (link == null) return;
        new Thread(() -> {
            try {
                ui.post(() -> progress.setVisibility(android.view.View.VISIBLE));
                say("Скачиваю...");
                File tgz = new File(getFilesDir(), "qemu.tar.gz");
                try (InputStream in = new URL(link).openStream();
                     FileOutputStream out = new FileOutputStream(tgz)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                home.mkdirs();
                Process p = new ProcessBuilder("tar", "-xzf", tgz.getAbsolutePath(),
                        "-C", home.getAbsolutePath()).redirectErrorStream(true).start();
                pump(p);
                p.waitFor();
                File[] bins = new File(home, "bin").listFiles();
                if (bins != null) for (File f : bins) f.setExecutable(true, false);
                if (bins == null || bins.length == 0) say("Ошибка: в архиве нет папки bin (нужен qemu-android-arm64.tar.gz)");
                else say("QEMU установлен.");
            } catch (Exception e) { say("Ошибка: " + e); }
            finally { ui.post(() -> progress.setVisibility(android.view.View.GONE)); }
        }).start();
    }

    void start() {
        if (proc != null) { say("Уже запущено"); return; }
        boolean arm = ARCHES[1].contentEquals(arch.getText());
        // XP/2003: нужна старая платформа i440fx (pc), IDE, rtl8139 и USB 1.1; на q35 будет синий экран 0xA5
        boolean legacy = ARCHES[2].contentEquals(arch.getText());
        boolean useUefi = uefi.isChecked() && !legacy;
        if (legacy && uefi.isChecked()) say("Старая Windows не умеет UEFI: переключатель UEFI проигнорирован.");
        File share = new File(home, "share/qemu");
        String d = disk.getText().toString().trim(), cd = iso.getText().toString().trim();
        List<String> c = new ArrayList<>(Arrays.asList(
                bin(arm ? "qemu-system-aarch64" : "qemu-system-x86_64"), "-L", share.getAbsolutePath(),
                "-m", ram.getText().toString().trim(), "-smp", legacy ? "1" : "2",
                "-accel", "tcg,thread=multi", "-display", "none", "-vnc", "127.0.0.1:0"));
        // у XP нет драйвера xHCI: тачскрин (usb-tablet) вешаем на USB 1.1 (UHCI)
        c.addAll(legacy ? Arrays.asList("-device", "piix3-usb-uhci", "-device", "usb-tablet")
                : Arrays.asList("-device", "qemu-xhci", "-device", "usb-tablet"));
        try {
            // UEFI: код прошивки только для чтения + копия vars (хранит настройки между запусками)
            if (arm || useUefi) {
                String code = arm ? "edk2-aarch64-code.fd" : "edk2-x86_64-code.fd";
                String tmpl = arm ? "edk2-arm-vars.fd" : "edk2-i386-vars.fd";
                File vars = new File(getFilesDir(), arm ? "vars-arm.fd" : "vars-x86.fd");
                if (!vars.exists()) copy(new File(share, tmpl), vars);
                c.addAll(Arrays.asList(
                        "-drive", "if=pflash,format=raw,unit=0,readonly=on,file=" + new File(share, code),
                        "-drive", "if=pflash,format=raw,unit=1,file=" + vars));
            }
            if (tpm.isChecked()) startTpm(c, arm);
            if (sound.isChecked()) {
                File fifo = new File(getFilesDir(), "audio.wav");
                fifo.delete();
                new ProcessBuilder("mkfifo", fifo.getAbsolutePath()).start().waitFor();
                audioFifo = fifo;
                audio = new AudioPlayer(fifo);
                audio.start();
                c.addAll(Arrays.asList(
                        "-audiodev", "wav,id=snd0,path=" + fifo + ",out.frequency=44100,out.channels=2,out.format=s16",
                        "-device", legacy ? "AC97,audiodev=snd0" : (arm ? "intel-hda" : "ich9-intel-hda")));
                if (!legacy) c.addAll(Arrays.asList("-device", "hda-output,audiodev=snd0"));
            }
        } catch (Exception e) {
            say("Ошибка подготовки: " + e);
            if (tpmProc != null) { tpmProc.destroy(); tpmProc = null; }
            stopAudio();
            return;
        }

        if (legacy) {
            // i440fx: встроенный IDE-контроллер PIIX (ide.0 / ide.1), его понимает XP без доп. драйверов
            c.addAll(Arrays.asList("-machine", "pc", "-cpu", cpuModel() != null ? cpuModel() : "qemu64", "-vga", "cirrus",
                    "-nic", "user,model=rtl8139,hostfwd=tcp:127.0.0.1:3389-:3389"));
            if (!d.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + d + ",if=none,id=hd0",
                    "-device", "ide-hd,drive=hd0,bus=ide.0,unit=0,bootindex=" + (cd.isEmpty() ? 0 : 1)));
            if (!cd.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + cd + ",format=raw,media=cdrom,readonly=on,if=none,id=cd0",
                    "-device", "ide-cd,drive=cd0,bus=ide.1,unit=0,bootindex=0"));
            c.addAll(Arrays.asList("-boot", "menu=on"));
        } else if (!arm) {
            c.addAll(Arrays.asList("-machine", "q35", "-cpu", cpuModel() != null ? cpuModel() : (useUefi ? "max" : "qemu64"),
                    "-vga", "std", "-nic", "user,model=e1000,hostfwd=tcp:127.0.0.1:3389-:3389"));
            // Диск и DVD на AHCI (q35): SeaBIOS/OVMF видят их как обычные HDD и DVD-привод.
            // bootindex=0 у DVD: если ISO выбран, загрузка идёт с него первой, затем с диска.
            if (!d.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + d + ",if=none,id=hd0",
                    "-device", "ide-hd,drive=hd0,bus=ide.0,bootindex=" + (cd.isEmpty() ? 0 : 1)));
            if (!cd.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + cd + ",format=raw,media=cdrom,readonly=on,if=none,id=cd0",
                    "-device", "ide-cd,drive=cd0,bus=ide.2,bootindex=0"));
            c.addAll(Arrays.asList("-boot", "menu=on"));   // F12 в SeaBIOS: выбор устройства загрузки
        } else {
            c.addAll(Arrays.asList("-machine", "virt", "-cpu", cpuModel() != null ? cpuModel() : "max",
                    "-device", "ramfb", "-device", "usb-kbd", "-nic", "user,model=e1000e,hostfwd=tcp:127.0.0.1:3389-:3389"));
            if (!d.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + d + ",if=none,id=hd0",
                    "-device", "nvme,drive=hd0,serial=qemu0"));
            if (!cd.isEmpty()) c.addAll(Arrays.asList("-drive", "file=" + cd + ",media=cdrom,if=none,id=cd0",
                    "-device", "usb-storage,drive=cd0,bootindex=0"));
        }
        if (!cd.isEmpty()) checkIso(cd);
        say("$ " + android.text.TextUtils.join(" ", c));
        run(c.toArray(new String[0]));
    }

    /** Проверяет ISO: есть ли El Torito и для чего он загрузочный (BIOS / UEFI), и пишет вывод в журнал. */
    void checkIso(String path) {
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            byte[] d = new byte[2048];
            boolean iso = false;
            long cat = -1;
            for (int sec = 16; sec < 32; sec++) {
                f.seek(sec * 2048L);
                f.readFully(d);
                if (!"CD001".equals(new String(d, 1, 5, "US-ASCII"))) break;
                iso = true;
                if (d[0] == 0 && "EL TORITO SPECIFICATION".equals(new String(d, 7, 23, "US-ASCII"))) {
                    cat = (d[0x47] & 0xFFL) | (d[0x48] & 0xFFL) << 8 | (d[0x49] & 0xFFL) << 16 | (d[0x4A] & 0xFFL) << 24;
                    break;
                }
                if ((d[0] & 0xFF) == 255) break;
            }
            if (!iso) { say("ISO: нет сигнатуры ISO9660. Выбран не тот файл или образ повреждён."); return; }
            if (cat < 0) { say("ISO: образ НЕ загрузочный (нет El Torito). Нужен другой файл."); return; }
            f.seek(cat * 2048L);
            f.readFully(d);
            boolean bios = (d[1] & 0xFF) == 0x00, efi = (d[1] & 0xFF) == 0xEF;
            for (int i = 64; i + 32 <= d.length; i += 32) {
                int h = d[i] & 0xFF;
                if (h != 0x90 && h != 0x91) continue;
                int pl = d[i + 1] & 0xFF;
                if (pl == 0x00) bios = true; else if (pl == 0xEF) efi = true;
            }
            if (bios && efi) say("ISO: загрузочный и для BIOS (SeaBIOS), и для UEFI.");
            else if (bios) say("ISO: загрузочный для BIOS (SeaBIOS).");
            else if (efi) say("ISO: загрузка ТОЛЬКО через UEFI. Включите переключатель «UEFI (OVMF)».");
            else say("ISO: El Torito есть, но для неизвестной платформы.");
        } catch (Exception e) { say("ISO: не удалось проверить: " + e); }
    }

    void stopAudio() {
        if (audio == null) return;
        audio.running = false;
        try { new RandomAccessFile(audioFifo, "rw").close(); } catch (Exception ignored) { }  // разбудить читателя
        audio = null;
    }

    void startTpm(List<String> c, boolean arm) throws Exception {
        File sw = new File(home, "bin/swtpm");
        if (!sw.exists()) throw new IOException("swtpm нет в сборке QEMU (см. лог Actions)");
        File dir = new File(getFilesDir(), "tpm");
        dir.mkdirs();
        String sock = new File(dir, "sock").getAbsolutePath();
        new File(sock).delete();
        tpmProc = new ProcessBuilder(sw.getAbsolutePath(), "socket", "--tpm2",
                "--tpmstate", "dir=" + dir.getAbsolutePath(),
                "--ctrl", "type=unixio,path=" + sock,
                "--flags", "not-need-init,startup-clear").redirectErrorStream(true).start();
        final Process t = tpmProc;
        new Thread(() -> { try { pump(t); } catch (IOException ignored) {} }).start();
        Thread.sleep(700);
        c.addAll(Arrays.asList("-chardev", "socket,id=chrtpm,path=" + sock,
                "-tpmdev", "emulator,id=tpm0,chardev=chrtpm",
                "-device", (arm ? "tpm-tis-device" : "tpm-tis") + ",tpmdev=tpm0"));
    }

    static void copy(File a, File b) throws IOException {
        try (InputStream i = new FileInputStream(a); OutputStream o = new FileOutputStream(b)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = i.read(buf)) > 0) o.write(buf, 0, n);
        }
    }

    void run(String[] cmd) {
        new Thread(() -> {
            try {
                Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                if (cmd[0].contains("qemu-system")) { proc = p; ui.post(this::refresh); }
                pump(p);
                int code = p.waitFor();
                say("Завершено, код " + code);
            } catch (Exception e) { say("Ошибка: " + e); }
            finally { if (cmd[0].contains("qemu-system")) { proc = null; if (tpmProc != null) { tpmProc.destroy(); tpmProc = null; } stopAudio(); ui.post(this::refresh); } }
        }).start();
    }

    void pump(Process p) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        String s;
        while ((s = r.readLine()) != null) say(s);
    }
}
