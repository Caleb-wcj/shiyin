package com.wangchenjie.shiyin;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int BG = 0xFF0D1413;
    private static final int ACCENT = 0xFF10B981;
    private static final int TEXT = 0xFFF4F7F6;
    private static final int MUTED = 0xFF9AA7A4;
    private static final int FAINT = 0xFF70807B;
    private static final int BUTTON_TEXT = 0xFF04241B;

    private static final String CHANNEL_ID = "shiyin_results";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private EditText input;
    private Button extractButton;
    private Button pasteButton;
    private Button openButton;
    private CheckBox autoPaste;
    private LinearLayout statusCard;
    private LinearLayout resultCard;
    private ProgressBar progressBar;
    private TextView statusText;
    private TextView resultText;
    private TextView resultMeta;

    private SharedPreferences prefs;
    private PowerManager.WakeLock wakeLock;
    private Runnable clipboardPoll;
    private String lastClipboardUrl;
    private String pendingUrl;
    private boolean running;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        configureWindow();
        buildUi();
        createNotificationChannel();
        requestNotificationPermission();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (autoPaste != null && autoPaste.isChecked()) {
            startClipboardPolling();
        }
    }

    @Override
    protected void onPause() {
        stopClipboardPolling();
        super.onPause();
    }

    // ---------------------------------------------------------------------
    // UI
    // ---------------------------------------------------------------------

    private void configureWindow() {
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(24), dp(22), dp(40));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        header.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.leftMargin = dp(14);
        header.addView(titles, titlesLp);
        titles.addView(text("拾音", 26, TEXT, true));
        TextView subtitle = text("复制链接，自动保存原视频音频为 MP3", 12, MUTED, false);
        subtitle.setPadding(0, dp(2), 0, 0);
        titles.addView(subtitle);
        addTopMargin(root, header, 0);

        addTopMargin(root, text("视频链接", 12, MUTED, false), 26);

        input = new EditText(this);
        input.setHint("粘贴抖音 / 视频号分享链接");
        input.setHintTextColor(0xFF6F7E7B);
        input.setTextColor(TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        input.setMinHeight(dp(56));
        input.setMaxLines(4);
        input.setSingleLine(false);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setHighlightColor(0x3310B981);
        input.setTextIsSelectable(true);
        addTopMargin(root, input, 8);

        extractButton = makeButton("提取 MP3", true);
        LinearLayout.LayoutParams extractLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        extractLp.topMargin = dp(12);
        root.addView(extractButton, extractLp);
        extractButton.setOnClickListener(v -> {
            String value = input.getText() == null ? "" : input.getText().toString().trim();
            if (value.isEmpty()) {
                toast("请先粘贴链接");
                return;
            }
            LinkParser.Match match = LinkParser.firstSupported(value);
            if (match == null) {
                toast("没找到抖音或视频号链接");
                return;
            }
            hideKeyboard();
            startExtraction(match.url);
        });

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        pasteButton = makeButton("读取剪贴板", false);
        Button rowPaste = pasteButton;
        row.addView(rowPaste, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        rowPaste.setOnClickListener(v -> {
            hideKeyboard();
            checkClipboard(true);
        });

        autoPaste = new CheckBox(this);
        autoPaste.setText("自动读取剪贴板");
        autoPaste.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        autoPaste.setTextColor(MUTED);
        autoPaste.setButtonTintList(ColorStateList.valueOf(ACCENT));
        autoPaste.setChecked(prefs.getBoolean("autoPaste", true));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        autoLp.leftMargin = dp(10);
        row.addView(autoPaste, autoLp);
        autoPaste.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("autoPaste", isChecked).apply();
            if (isChecked) startClipboardPolling();
            else stopClipboardPolling();
        });
        addTopMargin(root, row, 10);

        statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackgroundResource(R.drawable.bg_card);
        statusCard.setPadding(dp(16), dp(15), dp(16), dp(15));
        statusCard.setVisibility(View.GONE);

        statusText = text("", 13, 0xFFD7E2DE, false);
        statusCard.addView(statusText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF263531));
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        barLp.topMargin = dp(12);
        statusCard.addView(progressBar, barLp);
        addTopMargin(root, statusCard, 16);

        resultCard = new LinearLayout(this);
        resultCard.setOrientation(LinearLayout.VERTICAL);
        resultCard.setBackgroundResource(R.drawable.bg_card);
        resultCard.setPadding(dp(16), dp(15), dp(16), dp(15));
        resultCard.setVisibility(View.GONE);

        resultText = text("", 14, TEXT, true);
        resultCard.addView(resultText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resultMeta = text("", 11, MUTED, false);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(4);
        resultCard.addView(resultMeta, metaLp);

        openButton = makeButton("打开 MP3", false);
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        openLp.topMargin = dp(12);
        resultCard.addView(openButton, openLp);
        addTopMargin(root, resultCard, 12);

        TextView footer = text(
                "MP3 保存在「音乐 / 拾音」\n"
                        + "在抖音或视频号里点「分享」→「拾音」，就会自动提取音频。\n"
                        + "安卓限制后台读取剪贴板：复制链接后回到拾音即可，或直接分享到此应用。",
                11, FAINT, false);
        addTopMargin(root, footer, 26);
    }

    private Button makeButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, primary ? 15 : 12.5f);
        button.setTypeface(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL);
        button.setTextColor(primary ? BUTTON_TEXT : 0xFFD7E2DE);
        button.setBackgroundResource(primary ? R.drawable.bg_button : R.drawable.bg_button_outline);
        button.setStateListAnimator(null);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        return button;
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private void addTopMargin(LinearLayout parent, View child, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(marginDp);
        parent.addView(child, lp);
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value + 0.5f);
    }

    // ---------------------------------------------------------------------
    // Intent and clipboard
    // ---------------------------------------------------------------------

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String text = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence extra = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (extra != null) text = extra.toString();
            if (text == null) text = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            text = intent.getData().toString();
        }
        if (text == null) return;

        LinkParser.Match match = LinkParser.firstSupported(text);
        if (match == null) {
            if (input != null) input.setText(text);
            toast("没有识别到抖音或视频号链接");
            return;
        }
        input.setText(match.url);
        if (running) {
            pendingUrl = match.url;
            toast("当前任务完成后会自动处理这个链接");
        } else {
            startExtraction(match.url);
        }
    }

    private void startClipboardPolling() {
        if (autoPaste == null || !autoPaste.isChecked()) return;
        stopClipboardPolling();
        clipboardPoll = new Runnable() {
            @Override
            public void run() {
                if (autoPaste.isChecked()) {
                    checkClipboard(false);
                    ui.postDelayed(this, 1200);
                }
            }
        };
        ui.postDelayed(clipboardPoll, 600);
    }

    private void stopClipboardPolling() {
        if (clipboardPoll != null) {
            ui.removeCallbacks(clipboardPoll);
            clipboardPoll = null;
        }
    }

    private void checkClipboard(boolean manual) {
        ClipData clip;
        CharSequence text;
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (manager == null || !manager.hasPrimaryClip()) {
                if (manual) toast("剪贴板里没有抖音或视频号链接");
                return;
            }
            clip = manager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                if (manual) toast("剪贴板里没有抖音或视频号链接");
                return;
            }
            text = clip.getItemAt(0).coerceToText(this);
        } catch (Exception e) {
            if (manual) toast("无法读取剪贴板");
            return;
        }
        if (text == null) {
            if (manual) toast("剪贴板里没有抖音或视频号链接");
            return;
        }
        LinkParser.Match match = LinkParser.firstSupported(text.toString());
        if (match == null) {
            if (manual) toast("剪贴板里没有抖音或视频号链接");
            return;
        }

        if (manual) {
            input.setText(match.url);
            if (running) {
                toast("正在处理上一个任务");
            } else {
                startExtraction(match.url);
            }
            return;
        }

        if (running) return;
        if (match.url.equals(lastClipboardUrl)) return;
        lastClipboardUrl = match.url;
        input.setText(match.url);
        startExtraction(match.url);
    }

    // ---------------------------------------------------------------------
    // Extraction
    // ---------------------------------------------------------------------

    private void startExtraction(String url) {
        if (running) {
            toast("正在处理上一个任务");
            return;
        }
        LinkParser.Match match = LinkParser.firstSupported(url);
        if (match == null) {
            toast("没找到抖音或视频号链接");
            return;
        }

        running = true;
        lastClipboardUrl = match.url;
        input.setText(match.url);
        hideKeyboard();

        extractButton.setEnabled(false);
        extractButton.setAlpha(0.55f);
        pasteButton.setEnabled(false);
        resultCard.setVisibility(View.GONE);
        statusCard.setVisibility(View.VISIBLE);
        statusText.setText("正在解析链接…");
        progressBar.setIndeterminate(true);
        progressBar.setProgress(0);
        progressBar.setVisibility(View.VISIBLE);

        acquireWakeLock();
        final String link = match.url;
        executor.execute(() -> process(link));
    }

    private void process(String url) {
        File tempDir = new File(getCacheDir(), "task-" + System.currentTimeMillis());
        try {
            if (!tempDir.isDirectory() && !tempDir.mkdirs()) {
                throw new IOException("无法创建临时目录");
            }

            postStatus("正在解析链接…", true);
            MediaInfo info = Resolver.resolve(url);
            post(() -> input.setText(info.pageUrl));

            String userAgent = LinkParser.PLATFORM_DOUYIN.equals(info.platform)
                    ? Resolver.IPHONE_UA : Resolver.WECHAT_UA;
            String referer = LinkParser.PLATFORM_DOUYIN.equals(info.platform)
                    ? "https://www.douyin.com/" : "https://channels.weixin.qq.com/";

            File rawMp3 = new File(tempDir, "audio.raw.mp3");
            AudioExtractor.Result result = null;
            Exception lastAttemptError = null;
            int attempt = 0;
            for (String candidate : info.candidates) {
                attempt++;
                File media = new File(tempDir, "media-" + attempt + ".mp4");
                try {
                    postStatus("正在下载视频…", true);
                    Downloader.download(candidate, media, userAgent, referer, progress ->
                            postProgress("正在下载视频 " + Math.round(progress * 100) + "%",
                                    progress));
                    Log.d("Shiyin", "media " + attempt + " downloaded: " + media.length()
                            + " bytes");

                    //noinspection ResultOfMethodCallIgnored
                    rawMp3.delete();
                    postProgress("正在提取音频…", 0.9);
                    result = AudioExtractor.extract(media, rawMp3, 192,
                            progress -> postProgress(
                                    "正在提取音频 " + Math.round(progress * 100) + "%",
                                    0.9 + progress * 0.09));
                    break;
                } catch (Exception e) {
                    lastAttemptError = e;
                    Log.w("Shiyin", "attempt " + attempt + " failed: " + e.getMessage());
                    //noinspection ResultOfMethodCallIgnored
                    media.delete();
                    //noinspection ResultOfMethodCallIgnored
                    rawMp3.delete();
                }
            }
            if (result == null) {
                throw lastAttemptError != null ? lastAttemptError
                        : new IOException("视频下载失败");
            }

            byte[] cover = null;
            if (info.coverUrl != null) {
                cover = loadCoverJpeg(info.coverUrl);
            }

            String album = LinkParser.PLATFORM_DOUYIN.equals(info.platform) ? "抖音" : "视频号";
            File tagged = new File(tempDir, "audio.mp3");
            Mp3Tagger.write(rawMp3, tagged, info.title, info.author, album, cover);

            String baseName = StorageHelper.baseName(info.author, info.title);
            StorageHelper.Saved saved = StorageHelper.saveMp3(
                    getApplicationContext(), tagged, baseName, info.title, info.author);

            notifySaved(saved.displayName, saved.uri);

            String meta = String.format(Locale.CHINA, "%.1f kHz · %s · %s",
                    result.sampleRate / 1000f,
                    result.channels == 1 ? "单声道" : "立体声",
                    result.durationLabel());
            post(() -> onSuccess(saved.displayName, saved.uri, meta));
        } catch (Exception e) {
            Log.e("Shiyin", "extract failed", e);
            String message = friendly(e);
            post(() -> onError(message));
        } finally {
            deleteRecursively(tempDir);
            releaseWakeLock();
            post(this::finishRun);
        }
    }

    private void onSuccess(String name, Uri uri, String meta) {
        statusCard.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(false);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(100);
        statusText.setText("已保存 · " + name);
        resultCard.setVisibility(View.VISIBLE);
        resultText.setText(name);
        resultMeta.setText(meta);
        openButton.setOnClickListener(v -> openUri(uri));
        toast("已保存到「音乐 / 拾音」");
    }

    private void onError(String message) {
        statusCard.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(false);
        progressBar.setVisibility(View.GONE);
        statusText.setText("提取失败：" + message);
        resultCard.setVisibility(View.GONE);
        toast(message);
    }

    private void finishRun() {
        running = false;
        extractButton.setEnabled(true);
        extractButton.setAlpha(1f);
        pasteButton.setEnabled(true);
        if (pendingUrl != null && !isFinishing() && !isDestroyed()) {
            final String next = pendingUrl;
            pendingUrl = null;
            ui.post(() -> startExtraction(next));
        }
    }

    private void postStatus(String message, boolean indeterminate) {
        post(() -> {
            statusCard.setVisibility(View.VISIBLE);
            statusText.setText(message);
            progressBar.setIndeterminate(indeterminate);
            progressBar.setVisibility(View.VISIBLE);
            if (indeterminate) progressBar.setProgress(0);
        });
    }

    private void postProgress(String message, double progress) {
        int percent = (int) Math.round(progress * 100);
        post(() -> {
            statusCard.setVisibility(View.VISIBLE);
            statusText.setText(message);
            progressBar.setIndeterminate(false);
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setProgress(Math.max(0, Math.min(100, percent)));
        });
    }

    private byte[] loadCoverJpeg(String url) {
        try {
            byte[] bytes = Downloader.downloadBytes(url, Resolver.BROWSER_UA, 8 * 1024 * 1024);
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bitmap == null) return null;
            int max = 800;
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            float scale = Math.min(1f, max / (float) Math.max(width, height));
            if (scale < 1f) {
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, (int) (width * scale)),
                        Math.max(1, (int) (height * scale)), true);
                if (scaled != bitmap) bitmap.recycle();
                bitmap = scaled;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // Notifications
    // ---------------------------------------------------------------------

    private void createNotificationChannel() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "提取完成", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("MP3 保存完成后的提醒");
        manager.createNotificationChannel(channel);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
    }

    private void notifySaved(String name, Uri uri) {
        try {
            Context context = getApplicationContext();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "audio/mpeg");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    context, 1, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification notification = new Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("已保存为 MP3")
                    .setContentText(name)
                    .setStyle(new Notification.BigTextStyle().bigText(name))
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build();
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.notify((int) (System.currentTimeMillis() % 100000), notification);
            }
        } catch (Throwable ignored) {
        }
    }

    private void openUri(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "audio/mpeg");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            toast("没有找到可以播放 MP3 的应用");
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private void post(Runnable action) {
        ui.post(() -> {
            if (!isFinishing() && !isDestroyed()) {
                action.run();
            }
        });
    }

    private void hideKeyboard() {
        try {
            InputMethodManager manager =
                    (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (manager != null && input != null) {
                manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void acquireWakeLock() {
        try {
            PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
            if (manager == null) return;
            wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Shiyin:extract");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(10 * 60 * 1000L);
        } catch (Exception ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
        wakeLock = null;
    }

    private void deleteRecursively(File file) {
        if (file == null) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private String friendly(Exception error) {
        if (error instanceof java.net.UnknownHostException) {
            return "网络连接失败，请检查网络或代理";
        }
        if (error instanceof java.net.SocketTimeoutException) {
            return "网络超时，请重试";
        }
        if (error instanceof SecurityException) {
            return "权限不足，无法保存文件";
        }
        String message = error.getMessage();
        if (message != null && !message.trim().isEmpty()) return message;
        return "处理失败：" + error.getClass().getSimpleName();
    }

    private void toast(String message) {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
    }
}
