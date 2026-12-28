package io.github.tsangasuna.cameratoolkit;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {

    public static final String PREFS = "settings";
    public static final String KEY_HDR_OFF = "hdr_off_on_start";
    public static final String KEY_JPEG_QUALITY = "jpeg_quality";
    public static final boolean DEF_HDR_OFF = true;
    public static final int DEF_JPEG_QUALITY = 90;
    public static final int MIN_JPEG_QUALITY = 30;
    public static final int MAX_JPEG_QUALITY = 100;

    private TextView qualityLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean hdrOff = prefs.getBoolean(KEY_HDR_OFF, DEF_HDR_OFF);
        int quality = clamp(prefs.getInt(KEY_JPEG_QUALITY, DEF_JPEG_QUALITY));

        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("ColorOS 相机工具箱");
        title.setTextSize(22);
        root.addView(title);

        Switch hdrSwitch = new Switch(this);
        hdrSwitch.setText("启动相机时关闭自动 HDR");
        hdrSwitch.setChecked(hdrOff);
        hdrSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_HDR_OFF, isChecked).apply();
            writeConfigFile(prefs);
        });
        root.addView(hdrSwitch);

        qualityLabel = new TextView(this);
        qualityLabel.setPadding(0, pad, 0, 0);
        qualityLabel.setText("拍照图片质量（30-100，越低文件越小）：" + quality);
        root.addView(qualityLabel);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMin(MIN_JPEG_QUALITY);
        seekBar.setMax(MAX_JPEG_QUALITY);
        seekBar.setProgress(quality);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int q = clamp(progress);
                qualityLabel.setText("拍照图片质量（30-100，越低文件越小）：" + q);
                if (fromUser) {
                    prefs.edit().putInt(KEY_JPEG_QUALITY, q).apply();
                    writeConfigFile(prefs);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        root.addView(seekBar);

        TextView note = new TextView(this);
        note.setText("修改后下次启动相机生效（JPEG 与 HEIF/高效图片存储都生效）。\n仅适配 ColorOS 16 相机 6.020.951（OnePlus Ace 5），其他版本找不到 hook 点会自动跳过，不影响相机正常使用。");
        note.setPadding(0, pad, 0, 0);
        root.addView(note);

        setContentView(root);
        writeConfigFile(prefs);
    }

    @Override
    protected void onResume() {
        super.onResume();
        writeConfigFile(getSharedPreferences(PREFS, MODE_PRIVATE));
    }

    private static int clamp(int q) {
        if (q < MIN_JPEG_QUALITY) return MIN_JPEG_QUALITY;
        if (q > MAX_JPEG_QUALITY) return MAX_JPEG_QUALITY;
        return q;
    }

    /** Mirror settings to a file the camera process can read (camera holds MANAGE_EXTERNAL_STORAGE). */
    private void writeConfigFile(SharedPreferences prefs) {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) {
                return;
            }
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File f = new File(dir, "config.txt");
            String s = KEY_HDR_OFF + "=" + (prefs.getBoolean(KEY_HDR_OFF, DEF_HDR_OFF) ? "1" : "0") + "\n"
                    + KEY_JPEG_QUALITY + "=" + clamp(prefs.getInt(KEY_JPEG_QUALITY, DEF_JPEG_QUALITY)) + "\n";
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(s.getBytes(StandardCharsets.UTF_8));
            fos.close();
        } catch (Throwable ignored) {
        }
    }
}
