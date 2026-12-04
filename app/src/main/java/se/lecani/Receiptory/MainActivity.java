package se.lecani.Receiptory;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.LruCache;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.PopupMenu;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.exifinterface.media.ExifInterface;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Currency;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

public class MainActivity extends ComponentActivity {
    private static final int CAMERA_PERMISSION_REQUEST = 42;
    private static final String RELEASE_DOCS = "https://github.com/LEC1224/Receiptory/blob/3957efb81e1445b91dd530e823a2d7729f250d5a/";
    private static final String PRIVACY_POLICY_URL = RELEASE_DOCS + "PRIVACY_POLICY.md";
    private static final String TERMS_URL = RELEASE_DOCS + "TERMS.md";
    private static final String[] CATEGORY_ICONS = {
            "🧾", "🛒", "🍽", "🛠", "💻", "📱", "⛽", "🏥", "🏠", "👕",
            "✈", "🏨", "☕", "🎁", "🎓", "⚡", "🧴", "🧰", "📦", "💳"
    };

    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService receiptExecutor = Executors.newSingleThreadExecutor();
    private final LocalReceiptScanner receiptScanner = new LocalReceiptScanner();
    private final ExecutorService imageExecutor = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> imageCache = new LruCache<String, Bitmap>(
            (int) Math.max(4 * 1024, Runtime.getRuntime().maxMemory() / 1024 / 8)
    ) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount() / 1024;
        }
    };

    private FrameLayout root;
    private ReceiptStore receiptStore;
    private SettingsStore settingsStore;
    private AiConnection aiConnection = AiConnection.OFFLINE;
    private ReceiptAiClient aiClient;
    private okhttp3.Call activeAiCall;
    private ImageCapture imageCapture;
    private DateFilter activeFilter = DateFilter.all();
    private Palette palette;
    private String storageSearchQuery = "";
    private Runnable currentBackAction;
    private final OnBackPressedCallback pageBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            currentBackAction.run();
        }
    };
    private ImageButton shutterButton;
    private ProgressBar shutterProgress;
    private boolean captureInProgress = false;
    private ActivityResultLauncher<String> createBackupLauncher;
    private ActivityResultLauncher<String[]> restoreBackupLauncher;
    private boolean pendingRestoreReplace = false;
    private ScanSession activeScan;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        receiptStore = new ReceiptStore(this);
        receiptStore.ensureDefaultCategories();
        settingsStore = new SettingsStore(this);
        try {
            aiConnection = AiConnection.load(this);
        } catch (Exception unreadable) {
            toast("Reconnect your AI provider in Settings. On-device scanning is available.");
        }
        palette = Palette.from(this, settingsStore.getTheme());
        registerBackupRestoreLaunchers();
        applySystemBars();

        root = new FrameLayout(this);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safeArea = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, pageBackCallback);
        setContentView(root);
        String receiptId = savedInstanceState == null ? null : savedInstanceState.getString("scanReceipt");
        String capturePath = savedInstanceState == null ? null : savedInstanceState.getString("scanCapture");
        if (receiptId != null && receiptStore.getReceipt(receiptId) != null) {
            showReceiptDetail(receiptId, savedInstanceState.getBoolean("scanArchived"));
        } else if (capturePath != null && new File(capturePath).isFile()) {
            showCaptureReview(new File(capturePath));
        } else {
            showCamera();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        if (activeScan != null) {
            state.putString("scanReceipt", activeScan.receiptId);
            state.putString("scanCapture", activeScan.capturePath);
            state.putBoolean("scanArchived", activeScan.archived);
        }
        super.onSaveInstanceState(state);
    }

    private void registerBackupRestoreLaunchers() {
        createBackupLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/zip"),
                uri -> {
                    if (uri != null) {
                        exportBackup(uri);
                    }
                }
        );
        restoreBackupLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri != null) {
                        try {
                            getContentResolver().takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            );
                        } catch (SecurityException ignored) {
                        }
                        importBackup(uri, pendingRestoreReplace);
                    }
                }
        );
    }

    @Override
    protected void onDestroy() {
        cancelAiCall();
        if (activeScan != null) {
            activeScan.cancelled = true;
            activeScan = null;
        }
        super.onDestroy();
        cameraExecutor.shutdown();
        receiptExecutor.execute(receiptScanner::close);
        receiptExecutor.shutdown();
        imageExecutor.shutdown();
    }

    private void showCamera() {
        currentBackAction = null;
        captureInProgress = false;
        shutterButton = null;
        shutterProgress = null;
        FrameLayout cameraRoot = new FrameLayout(this);
        cameraRoot.setBackgroundColor(Color.BLACK);
        transitionRootView(cameraRoot, Color.BLACK);
        attachSwipe(cameraRoot, this::showCategories, this::showSettings);

        PreviewView previewView = new PreviewView(this);
        previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        cameraRoot.addView(previewView, matchParent());

        LinearLayout cameraHeader = cameraHeader();
        FrameLayout.LayoutParams headerParams = new FrameLayout.LayoutParams(wrap(), dp(46), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        headerParams.topMargin = dp(34);
        cameraRoot.addView(cameraHeader, headerParams);

        ImageButton settingsButton = floatingIconButton(R.drawable.ic_settings);
        settingsButton.setContentDescription("Settings");
        FrameLayout.LayoutParams settingsParams = cornerButtonParams(Gravity.TOP | Gravity.START);
        cameraRoot.addView(settingsButton, settingsParams);
        settingsButton.setOnClickListener(view -> showSettings());

        ImageButton storageButton = floatingIconButton(R.drawable.ic_folder);
        storageButton.setContentDescription("Storage");
        FrameLayout.LayoutParams storageParams = cornerButtonParams(Gravity.TOP | Gravity.END);
        cameraRoot.addView(storageButton, storageParams);
        storageButton.setOnClickListener(view -> showCategories());

        FrameLayout shutterFrame = new FrameLayout(this);
        ImageButton shutter = new ImageButton(this);
        shutter.setContentDescription("Take receipt photo");
        shutterButton = shutter;
        shutter.setImageResource(R.drawable.ic_camera);
        shutter.setColorFilter(palette.accent);
        shutter.setPadding(dp(20), dp(20), dp(20), dp(20));
        shutter.setScaleType(ImageView.ScaleType.CENTER);
        GradientDrawable shutterBackground = new GradientDrawable();
        shutterBackground.setShape(GradientDrawable.OVAL);
        shutterBackground.setColor(palette.shutter);
        shutterBackground.setStroke(dp(5), palette.shutterRing);
        shutter.setBackground(withRipple(shutterBackground));
        installPressFeedback(shutter);
        shutterFrame.addView(shutter, matchParent());

        ProgressBar progress = new ProgressBar(this);
        shutterProgress = progress;
        progress.setVisibility(View.GONE);
        progress.setIndeterminate(true);
        progress.setAlpha(0.9f);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER);
        shutterFrame.addView(progress, progressParams);

        FrameLayout.LayoutParams shutterParams = new FrameLayout.LayoutParams(dp(76), dp(76), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        shutterParams.bottomMargin = dp(36);
        cameraRoot.addView(shutterFrame, shutterParams);
        shutter.setOnClickListener(view -> captureReceipt());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera(previewView);
        } else {
            requestCameraPermissionWithContext();
        }
    }

    private void startCamera(PreviewView previewView) {
        ListenableFuture<ProcessCameraProvider> providerFuture = ProcessCameraProvider.getInstance(this);
        providerFuture.addListener(() -> {
            try {
                ProcessCameraProvider provider = providerFuture.get();
                Preview preview = new Preview.Builder().build();
                imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build();

                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture);
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
            } catch (Exception exception) {
                toast("Camera could not start: " + exception.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void captureReceipt() {
        if (captureInProgress) {
            return;
        }
        if (imageCapture == null) {
            toast("Camera is not ready yet.");
            return;
        }

        setCaptureInProgress(true);
        File outputFile = new File(getCacheDir(), "capture_" + System.currentTimeMillis() + ".jpg");
        ImageCapture.OutputFileOptions options = new ImageCapture.OutputFileOptions.Builder(outputFile).build();
        imageCapture.takePicture(options, cameraExecutor, new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults outputFileResults) {
                runOnUiThread(() -> showCaptureReview(outputFile));
            }

            @Override
            public void onError(@NonNull ImageCaptureException exception) {
                runOnUiThread(() -> {
                    setCaptureInProgress(false);
                    toast("Could not take photo: " + exception.getMessage());
                });
            }
        });
    }

    private void setCaptureInProgress(boolean inProgress) {
        captureInProgress = inProgress;
        if (shutterButton != null) {
            shutterButton.setEnabled(!inProgress);
            shutterButton.setAlpha(inProgress ? 0.5f : 1.0f);
            shutterButton.setColorFilter(inProgress ? palette.muted : palette.accent);
        }
        if (shutterProgress != null) {
            shutterProgress.setVisibility(inProgress ? View.VISIBLE : View.GONE);
        }
    }

    private void showCaptureReview(File photoFile) {
        currentBackAction = this::showCamera;
        FrameLayout reviewRoot = new FrameLayout(this);
        reviewRoot.setBackgroundColor(Color.BLACK);
        transitionRootView(reviewRoot, Color.BLACK);

        ImageView imageView = new ImageView(this);
        loadPhoto(imageView, photoFile, 420, 760, ImageView.ScaleType.FIT_CENTER);
        reviewRoot.addView(imageView, matchParent());

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(dp(16), dp(16), dp(16), dp(36));
        FrameLayout.LayoutParams actionParams = new FrameLayout.LayoutParams(match(), wrap(), Gravity.BOTTOM);
        reviewRoot.addView(actions, actionParams);

        Button retake = secondaryButton("Retake");
        actions.addView(retake, weightedButton());
        retake.setOnClickListener(view -> showCamera());

        Button submit = primaryButton("Scan receipt");
        actions.addView(submit, weightedButton());
        submit.setOnClickListener(view -> submitReceipt(photoFile));

        Button manual = secondaryButton("Save manually");
        actions.addView(manual, weightedButton());
        manual.setOnClickListener(view -> saveManualReceipt(photoFile));
    }

    private void submitReceipt(File photoFile) {
        ScanSession session = beginScan(null, photoFile.getAbsolutePath(), false, () -> showCaptureReview(photoFile));
        if (session == null) return;
        receiptExecutor.execute(() -> {
            try {
                ReceiptExtraction extraction = receiptScanner.scan(photoFile, Locale.getDefault(), session);
                if (session.cancelled) return;
                File storedPhoto = receiptStore.savePhoto(Uri.fromFile(photoFile));
                runOnUiThread(() -> {
                    if (!finishScan(session)) {
                        storedPhoto.delete();
                        return;
                    }
                    long now = System.currentTimeMillis();
                    Receipt receipt = new Receipt(UUID.randomUUID().toString(),
                            resolveCategoryId(extraction.merchantId, extraction.merchant, extraction.items),
                            extraction.merchant, extraction.date, extraction.total, storedPhoto.getAbsolutePath(),
                            extraction.items, extraction.rawText, now, false, Receipt.AI_SCAN_EXTRACTED, now, "");
                    for (ReceiptExtraction.Field field : ReceiptExtraction.Field.values()) {
                        receipt.scanDetails.apply(extraction, field);
                    }
                    receipt.scanDetails.suggestedCategory = rememberedCategory(extraction.merchantId, extraction.merchant) == null;
                    receipt.itemsNeedReview = extraction.itemsNeedReview;
                    try {
                        receiptStore.addScannedReceipt(receipt);
                        showReceiptDetail(receipt.id, false, session.quickForAi);
                    } catch (java.io.IOException failure) {
                        storedPhoto.delete();
                        toast("Could not save the scanned receipt.");
                        showCaptureReview(photoFile);
                    }
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    if (!finishScan(session)) return;
                    toast("Scan failed: " + exception.getMessage());
                    showCaptureReview(photoFile);
                });
            }
        });
    }

    private void saveManualReceipt(File photoFile) {
        showLoading("Saving receipt...");
        receiptExecutor.execute(() -> {
            try {
                File storedPhoto = receiptStore.savePhoto(Uri.fromFile(photoFile));
                Receipt receipt = new Receipt(
                        UUID.randomUUID().toString(),
                        defaultCategoryId(),
                        "",
                        "",
                        null,
                        storedPhoto.getAbsolutePath(),
                        new ArrayList<>(),
                        "",
                        System.currentTimeMillis(),
                        false,
                        Receipt.AI_SCAN_MANUAL,
                        0,
                        ""
                );
                receipt.scanDetails.suggestedCategory = true;
                receiptStore.addReceipt(receipt);
                afterReceiptWork(() -> showEditReceipt(receipt.id));
            } catch (Exception exception) {
                afterReceiptWork(() -> {
                    toast(exception.getMessage());
                    showCaptureReview(photoFile);
                });
            }
        });
    }

    private void afterReceiptWork(Runnable action) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                action.run();
            }
        });
    }

    private Category rememberedCategory(String merchantId, String merchant) {
        return receiptStore.getCategory(settingsStore.categoryForMerchant(merchantId, merchant));
    }

    private String scanCategoryName(String merchantId, String merchant, List<ReceiptItem> items) {
        Category remembered = rememberedCategory(merchantId, merchant);
        if (remembered != null) return remembered.name;
        String name = ReceiptCategorizer.suggest(merchantId, merchant, items);
        return settingsStore.allowSuggestedCategories() || categoryIdForName(name) != null ? name : "Other";
    }

    private String resolveCategoryId(String merchantId, String merchant, List<ReceiptItem> items) {
        Category remembered = rememberedCategory(merchantId, merchant);
        if (remembered != null) return remembered.id;
        String name = ReceiptCategorizer.suggest(merchantId, merchant, items);
        String existing = categoryIdForName(name);
        if (existing != null) return existing;
        return settingsStore.allowSuggestedCategories()
                ? receiptStore.addAiSuggestedCategory(name).id
                : defaultCategoryId();
    }

    private String categoryIdForName(String name) {
        for (Category category : receiptStore.getCategories()) {
            if (category.name.equalsIgnoreCase(name)) {
                return category.id;
            }
        }
        return null;
    }

    private String defaultCategoryId() {
        for (Category category : receiptStore.getCategories()) {
            if ("Other".equalsIgnoreCase(category.name)) {
                return category.id;
            }
        }
        return receiptStore.addCategory("Other").id;
    }

    private void showSettings() {
        ScrollView scrollView = page("Settings", this::showCamera);
        attachSwipe(scrollView, this::showCamera, null);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        LinearLayout appearanceCard = card();
        appearanceCard.addView(label("Appearance"));

        RadioGroup themeGroup = new RadioGroup(this);
        themeGroup.setOrientation(RadioGroup.VERTICAL);
        addThemeOption(themeGroup, SettingsStore.THEME_SYSTEM, "System");
        addThemeOption(themeGroup, SettingsStore.THEME_LIGHT, "Bright");
        addThemeOption(themeGroup, SettingsStore.THEME_DARK, "Dark");
        appearanceCard.addView(themeGroup, matchWrap());
        content.addView(appearanceCard, matchWrap());

        LinearLayout scanCard = card();
        scanCard.addView(label("Receipt scanning"));
        Button connection = secondaryButton("Scan provider · " + aiConnection.provider.label);
        scanCard.addView(connection, compactButtonParams());
        connection.setOnClickListener(v -> chooseScanProvider(connection));
        CheckBox allowSuggestedCategories = new CheckBox(this);
        allowSuggestedCategories.setText("Suggest new categories");
        allowSuggestedCategories.setTextColor(palette.text);
        allowSuggestedCategories.setTextSize(15);
        allowSuggestedCategories.setChecked(settingsStore.allowSuggestedCategories());
        allowSuggestedCategories.setPadding(dp(6), dp(8), dp(6), dp(8));
        scanCard.addView(allowSuggestedCategories, matchWrap());
        content.addView(scanCard, matchWrap());

        LinearLayout trustCard = card();
        trustCard.addView(label("Trust and privacy"));
        trustCard.addView(subtitle("See how receipt photos and data are stored and exported."));
        Button trust = iconButtonText(R.drawable.ic_receipt, "Open trust and privacy");
        trustCard.addView(trust, compactButtonParams());
        trust.setOnClickListener(view -> showTrustAndPrivacy());
        content.addView(trustCard, matchWrap());

        LinearLayout moneyCard = card();
        moneyCard.addView(label("Currency"));

        EditText currency = input("Currency code");
        currency.setText(settingsStore.getCurrencyCode());
        moneyCard.addView(currency, matchWrap());
        content.addView(moneyCard, matchWrap());

        LinearLayout backupCard = card();
        backupCard.addView(label("Local backup"));
        backupCard.addView(subtitle("Export creates a zip file with local receipt records and stored photos. Restore imports a backup onto this device."));
        Button backup = iconButtonText(R.drawable.ic_folder, "Back up receipts");
        backupCard.addView(backup, compactButtonParams());
        backup.setOnClickListener(view -> startBackup());
        Button restore = iconButtonText(R.drawable.ic_folder, "Restore backup");
        backupCard.addView(restore, compactButtonParams());
        restore.setOnClickListener(view -> showRestoreChoiceDialog());
        content.addView(backupCard, matchWrap());

        Button save = primaryButton("Save settings");
        content.addView(save, matchWrap());
        save.setOnClickListener(view -> {
            settingsStore.setAllowSuggestedCategories(allowSuggestedCategories.isChecked());
            settingsStore.setCurrencyCode(currency.getText().toString());
            int checkedId = themeGroup.getCheckedRadioButtonId();
            View checked = themeGroup.findViewById(checkedId);
            if (checked != null && checked.getTag() instanceof String) {
                settingsStore.setTheme((String) checked.getTag());
            }
            palette = Palette.from(this, settingsStore.getTheme());
            applySystemBars();
            showCamera();
        });

    }

    private void startBackup() {
        String fileName = "receiptory-backup-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date())
                + ".zip";
        createBackupLauncher.launch(fileName);
    }

    private void exportBackup(Uri uri) {
        showLoading("Creating backup...");
        receiptExecutor.execute(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                if (output == null) {
                    throw new IllegalStateException("Could not open backup destination.");
                }
                receiptStore.exportBackup(output);
                runOnUiThread(() -> {
                    toast("Backup created.");
                    showSettings();
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    toast("Backup failed: " + exception.getMessage());
                    showSettings();
                });
            }
        });
    }

    private void showRestoreChoiceDialog() {
        String[] choices = {"Merge with current data", "Replace current data"};
        new AlertDialog.Builder(this)
                .setTitle("Restore backup")
                .setItems(choices, (dialog, which) -> {
                    pendingRestoreReplace = which == 1;
                    restoreBackupLauncher.launch(new String[]{"application/zip", "application/octet-stream", "*/*"});
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importBackup(Uri uri, boolean replace) {
        showLoading(replace ? "Replacing from backup..." : "Merging backup...");
        receiptExecutor.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) {
                    throw new IllegalStateException("Could not open backup.");
                }
                ReceiptStore.RestoreResult result = receiptStore.importBackup(input, replace);
                runOnUiThread(() -> {
                    toast("Restore complete: " + result.addedReceipts + " receipts, "
                            + result.addedCategories + " categories"
                            + (result.skippedReceipts > 0 ? ", " + result.skippedReceipts + " skipped" : "") + ".");
                    showCategories();
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    toast("Restore failed: " + exception.getMessage());
                    showSettings();
                });
            }
        });
    }

    private void chooseScanProvider(Button button) {
        AiConnection.Provider[] providers = AiConnection.Provider.values();
        String[] names = new String[providers.length];
        for (int i = 0; i < providers.length; i++) names[i] = providers[i].label;
        new AlertDialog.Builder(this).setTitle("Scan provider")
                .setSingleChoiceItems(names, aiConnection.provider.ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    AiConnection.Provider selected = providers[index];
                    if (selected == AiConnection.Provider.OFFLINE) {
                        saveAiConnection(AiConnection.OFFLINE, button);
                    } else {
                        configureScanProvider(selected, button);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void configureScanProvider(AiConnection.Provider provider, Button button) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), dp(12));
        form.addView(subtitle("Uncertain new scans send recognized receipt text to this provider. You can also check a saved receipt. Photos stay on your device. Your provider’s charges or usage limits apply."));
        boolean same = aiConnection.provider == provider;
        boolean codex = provider == AiConnection.Provider.CODEX;
        if (codex) {
            form.addView(subtitle("Enter the HTTPS /scan address and pairing token from the computer where you signed in to Codex."));
            Button setup = secondaryButton("Set up the Codex companion");
            setup.setOnClickListener(v -> openExternalUrl(RELEASE_DOCS + "companion/README.md"));
            form.addView(setup);
        }
        if (!provider.customUrl()) form.addView(subtitle("Model · " + provider.model));
        EditText url = input(codex ? "HTTPS companion URL" : "HTTPS chat completions URL");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (provider.customUrl()) {
            form.addView(url);
            if (same) url.setText(aiConnection.url);
        }
        EditText model = input("Model ID");
        if (provider == AiConnection.Provider.CUSTOM) {
            form.addView(model);
            if (same) model.setText(aiConnection.model);
        }
        String credential = codex ? "Pairing token" : provider == AiConnection.Provider.CUSTOM ? "API key (optional)" : "API key";
        EditText key = input(credential);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSingleLine(true);
        key.setSaveEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26) key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(key);
        if (same && !aiConnection.key.isEmpty()) form.addView(subtitle("Leave the credential blank to keep it for the same address. Choosing On device removes the saved connection."));
        TextView error = subtitle("");
        error.setVisibility(View.GONE);
        form.addView(error);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(provider.label).setView(scroll)
                .setPositiveButton("Save connection", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                AiConnection value = AiConnection.configure(provider, url.getText().toString(),
                        model.getText().toString(), key.getText().toString(), aiConnection);
                if (saveAiConnection(value, button)) dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
                error.setVisibility(View.VISIBLE);
            }
        }));
        dialog.show();
    }

    private boolean saveAiConnection(AiConnection value, Button button) {
        try {
            value.save(this);
            aiConnection = value;
            button.setText("Scan provider · " + value.provider.label);
            return true;
        } catch (Exception failure) {
            toast("Could not save the connection in protected device storage.");
            return false;
        }
    }

    private void showTrustAndPrivacy() {
        ScrollView scrollView = page("Trust and privacy", this::showSettings);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        LinearLayout localCard = card();
        localCard.addView(label("Stored on this device"));
        localCard.addView(subtitle("Your receipts and photos are stored on this device. If you connect an AI provider, it receives recognized receipt text for the scans it checks. Receipt photos stay on this device during scanning."));
        content.addView(localCard, matchWrap());

        LinearLayout controlCard = card();
        controlCard.addView(label("Deletion and export"));
        controlCard.addView(subtitle("Deleting a receipt removes its local record and stored photo. Deleting a category removes that local category and the receipts/photos in it."));
        controlCard.addView(subtitle("Export creates a zip backup containing local receipt data and photos. Restore reads a selected backup file and imports it onto this device."));
        controlCard.addView(subtitle("Use a backup to keep your receipts if you change phones or reinstall."));
        content.addView(controlCard, matchWrap());

        LinearLayout permissionCard = card();
        permissionCard.addView(label("Permissions"));
        permissionCard.addView(subtitle("Camera access is used to photograph receipts. Policy links open in your browser."));
        content.addView(permissionCard, matchWrap());

        LinearLayout linksCard = card();
        linksCard.addView(label("Policies"));
        Button privacy = iconButtonText(R.drawable.ic_receipt, "Privacy Policy");
        linksCard.addView(privacy, compactButtonParams());
        privacy.setOnClickListener(view -> openExternalUrl(PRIVACY_POLICY_URL));
        Button terms = iconButtonText(R.drawable.ic_receipt, "Terms");
        linksCard.addView(terms, compactButtonParams());
        terms.setOnClickListener(view -> openExternalUrl(TERMS_URL));
        content.addView(linksCard, matchWrap());
    }

    private void showCategories() {
        ScrollView scrollView = page("Storage", this::showCamera);
        attachSwipe(scrollView, null, this::showCamera);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        LinearLayout tools = row();
        ImageButton filter = toolbarIconButton(R.drawable.ic_filter);
        ImageButton addCategory = toolbarIconButton(R.drawable.ic_add);
        tools.addView(filter, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, 1, 1);
        tools.addView(new View(this), spacer);
        tools.addView(addCategory, new LinearLayout.LayoutParams(dp(52), dp(52)));
        content.addView(tools, matchWrap());
        content.addView(chip("Filter: " + activeFilter.label()));
        filter.setOnClickListener(view -> showFilterDialog());
        addCategory.setOnClickListener(view -> showCreateCategoryDialog());

        addMonthlySummaryDashboard(content);

        Button archive = iconButtonText(R.drawable.ic_folder, "Archived receipts");
        content.addView(archive, compactButtonParams());
        archive.setOnClickListener(view -> showArchivedReceipts());

        List<Receipt> unscannedReceipts = receiptStore.getUnscannedReceipts();
        if (!unscannedReceipts.isEmpty()) {
            Button scanAll = iconButtonText(R.drawable.ic_spark, "Scan all unscanned (" + unscannedReceipts.size() + ")");
            content.addView(scanAll, compactButtonParams());
            scanAll.setOnClickListener(view -> confirmScanAllUnscanned());
        }

        LinearLayout searchRow = row();
        EditText search = input("Search receipts");
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setText(storageSearchQuery);
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(0, dp(52), 1);
        searchParams.rightMargin = dp(10);
        searchRow.addView(search, searchParams);
        ImageButton searchButton = toolbarIconButton(R.drawable.ic_search);
        searchRow.addView(searchButton, new LinearLayout.LayoutParams(dp(52), dp(52)));
        content.addView(searchRow, matchWrap());

        LinearLayout searchResults = new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        content.addView(searchResults, matchWrap());

        LinearLayout categoryList = new LinearLayout(this);
        categoryList.setOrientation(LinearLayout.VERTICAL);
        content.addView(categoryList, matchWrap());

        int categoryIndex = 0;
        for (Category category : receiptStore.getCategories()) {
            LinearLayout card = categoryCard(category);
            card.setOnClickListener(view -> showCategory(category.id));
            categoryList.addView(card);
            animateListItem(card, categoryIndex++);
        }
        renderStorageSearchResults(storageSearchQuery, searchResults, categoryList);
        Runnable runSearch = () -> {
            storageSearchQuery = search.getText().toString();
            renderStorageSearchResults(storageSearchQuery, searchResults, categoryList);
        };
        searchButton.setOnClickListener(view -> runSearch.run());
        search.setOnEditorActionListener((view, actionId, event) -> {
            boolean keyboardSearch = actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE;
            boolean enterKey = event != null
                    && event.getAction() == KeyEvent.ACTION_UP
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (keyboardSearch || enterKey) {
                runSearch.run();
                return true;
            }
            return false;
        });

    }

    private void showCategory(String categoryId) {
        Category category = receiptStore.getCategory(categoryId);
        if (category == null) {
            showCategories();
            return;
        }

        ScrollView scrollView = page(category.icon + " " + category.name, this::showCategories);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);
        content.addView(subtitle("Total spent: " + formatTotals(spendingByCurrency(
                receiptStore.getReceiptsForCategory(categoryId), activeFilter))));

        Button editCategory = iconButtonText(R.drawable.ic_edit, "Edit category");
        content.addView(editCategory, compactButtonParams());
        editCategory.setOnClickListener(view -> showEditCategoryDialog(category.id));

        Button deleteCategory = iconButtonText(R.drawable.ic_close, "Delete category");
        content.addView(deleteCategory, compactButtonParams());
        deleteCategory.setOnClickListener(view -> confirmDeleteCategory(category.id));

        List<Receipt> receipts = receiptStore.getReceiptsForCategory(categoryId);
        if (receipts.isEmpty()) {
            content.addView(subtitle("No receipts in this category yet."));
        }

        int receiptIndex = 0;
        for (Receipt receipt : receipts) {
            if (!activeFilter.matches(receipt.date)) {
                continue;
            }
            LinearLayout entry = receiptEntry(receipt);
            entry.setOnClickListener(view -> showReceiptDetail(receipt.id));
            content.addView(entry);
            animateListItem(entry, receiptIndex++);
        }

    }

    private void showArchivedReceipts() {
        ScrollView scrollView = page("Archived receipts", this::showCategories);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        List<Receipt> archivedReceipts = receiptStore.getArchivedReceipts();
        content.addView(subtitle("Archived total: " + formatTotals(spendingByCurrency(archivedReceipts, activeFilter))));
        content.addView(chip("Filter: " + activeFilter.label()));

        if (archivedReceipts.isEmpty()) {
            content.addView(subtitle("No archived receipts."));
            return;
        }

        Map<String, Map<String, Double>> categoryTotals = new java.util.TreeMap<>();
        int visibleReceipts = 0;
        for (Receipt receipt : archivedReceipts) {
            if (!activeFilter.matches(receipt.date)) {
                continue;
            }
            visibleReceipts++;
            if (hasSummaryAmount(receipt)) {
                categoryTotals.computeIfAbsent(currencyFor(receipt), code -> new HashMap<>())
                        .merge(receipt.categoryId, receipt.totalForSummaries(), Double::sum);
            }
        }
        if (visibleReceipts == 0) {
            content.addView(subtitle("No archived receipts match this filter."));
            return;
        }

        content.addView(label("Archived category totals"));
        for (Map.Entry<String, Map<String, Double>> group : categoryTotals.entrySet()) {
            if (categoryTotals.size() > 1) content.addView(subtitle(group.getKey()));
            List<Map.Entry<String, Double>> ranked = new ArrayList<>(group.getValue().entrySet());
            ranked.sort((left, right) -> Double.compare(right.getValue(), left.getValue()));
            double max = ranked.get(0).getValue();
            for (Map.Entry<String, Double> entry : ranked) {
                Category category = receiptStore.getCategory(entry.getKey());
                String name = category == null ? "Deleted category" : category.icon + " " + category.name;
                content.addView(categorySpendRow(name, entry.getValue(), max, group.getKey()), matchWrap());
            }
        }

        content.addView(label("Receipts"));
        int archivedReceiptIndex = 0;
        for (Receipt receipt : archivedReceipts) {
            if (!activeFilter.matches(receipt.date)) {
                continue;
            }
            LinearLayout entry = receiptEntry(receipt);
            entry.setOnClickListener(view -> showReceiptDetail(receipt.id, true));
            content.addView(entry);
            animateListItem(entry, archivedReceiptIndex++);
        }
    }

    private void showReceiptDetail(String receiptId) {
        showReceiptDetail(receiptId, false);
    }

    private void showReceiptDetail(String receiptId, boolean fromArchiveView) {
        showReceiptDetail(receiptId, fromArchiveView, false);
    }

    private void showReceiptDetail(String receiptId, boolean fromArchiveView, boolean checkUncertain) {
        Receipt receipt = receiptStore.getReceipt(receiptId);
        if (receipt == null) {
            if (fromArchiveView) {
                showArchivedReceipts();
            } else {
                showCategories();
            }
            return;
        }

        Category category = receiptStore.getCategory(receipt.categoryId);
        Runnable backAction = fromArchiveView || receipt.archived
                ? this::showArchivedReceipts
                : () -> showCategory(receipt.categoryId);
        ScrollView scrollView = page(receipt.merchant == null || receipt.merchant.trim().isEmpty() ? "Receipt" : receipt.merchant, backAction);
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        ImageView photo = new ImageView(this);
        loadPhoto(photo, new File(receipt.photoPath), 360, 210, ImageView.ScaleType.CENTER_CROP);
        content.addView(photo, new LinearLayout.LayoutParams(match(), dp(210)));
        photo.setOnClickListener(view -> showFullscreenPhoto(receipt.id));
        installPressFeedback(photo);

        String status = receipt.archived ? " · Archived" : "";
        content.addView(subtitle((receipt.date.isEmpty() ? "Date missing" : receipt.date) + " · "
                + (category == null ? "Uncategorized" : category.name) + status));
        if (!receipt.scanDetails.branch.isEmpty()) content.addView(subtitle(receipt.scanDetails.branch));
        content.addView(chip(scanLabel(receipt)));
        content.addView(title(receiptMoney(receipt, receipt.total)));

        boolean review = receipt.isAiExtracted() && needsReview(receipt);
        if (review) {
            content.addView(subtitle(reviewNote(receipt)));
        }
        Button edit = iconButtonText(R.drawable.ic_edit, review ? "Review & edit" : "Edit receipt");
        content.addView(edit, compactButtonParams());
        edit.setOnClickListener(view -> showEditReceipt(receipt.id));
        if (aiConnection.provider != AiConnection.Provider.OFFLINE && !receipt.rawText.trim().isEmpty()
                && !ReceiptDocument.isNonReceipt(receipt.rawText)) {
            Button check = secondaryButton("Check with " + aiConnection.provider.label);
            content.addView(check, compactButtonParams());
            TextView result = subtitle("");
            result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            result.setVisibility(View.GONE);
            content.addView(result, matchWrap());
            check.setOnClickListener(v -> checkWithAi(receipt, check, result, fromArchiveView));
            if (checkUncertain && review) check.performClick();
        }

        if (hasPhoto(receipt)) {
            Button scan = iconButtonText(R.drawable.ic_spark, receipt.isAiExtracted() ? "Scan again"
                    : receipt.isAiUnscanned() ? "Scan missing details" : "Retry scan");
            content.addView(scan, compactButtonParams());
            scan.setOnClickListener(view -> scanReceipt(receipt.id, fromArchiveView || receipt.archived));
        }

        addReceiptLines(content, receipt, "Items", ReceiptItem.Kind.PRODUCT, ReceiptItem.Kind.RETURN);
        addReceiptLines(content, receipt, "Adjustments", ReceiptItem.Kind.DEPOSIT,
                ReceiptItem.Kind.DISCOUNT, ReceiptItem.Kind.ROUNDING, ReceiptItem.Kind.TAX, ReceiptItem.Kind.FEE);
        addReceiptLines(content, receipt, "Other lines", ReceiptItem.Kind.INFORMATION, ReceiptItem.Kind.PAYMENT);

        if (review) addFieldEvidenceButtons(content, receipt);
        String suggested = ReceiptCategorizer.suggest(receipt.scanDetails.merchantId, receipt.merchant, receipt.items);
        if (category != null && "Other".equalsIgnoreCase(category.name) && !"Other".equals(suggested)
                && (settingsStore.allowSuggestedCategories() || categoryIdForName(suggested) != null)
                && rememberedCategory(receipt.scanDetails.merchantId, receipt.merchant) == null) {
            Button move = secondaryButton("Move to " + suggested);
            content.addView(move, compactButtonParams());
            move.setOnClickListener(view -> {
                String id = categoryIdForName(suggested);
                if (id == null) id = receiptStore.addAiSuggestedCategory(suggested).id;
                receiptStore.moveReceipt(receipt.id, id);
                settingsStore.rememberCategory(receipt.scanDetails.merchantId, receipt.merchant, id);
                showReceiptDetail(receipt.id, fromArchiveView);
            });
        }
        Button textButton = secondaryButton("Extracted text");
        LinearLayout rawTextCard = card();
        rawTextCard.addView(subtitle(receipt.rawText.isEmpty() ? "No text extracted." : receipt.rawText));
        rawTextCard.setVisibility(View.GONE);
        content.addView(textButton, compactButtonParams());
        content.addView(rawTextCard, matchWrap());
        textButton.setOnClickListener(view -> {
            boolean expand = rawTextCard.getVisibility() != View.VISIBLE;
            rawTextCard.setVisibility(expand ? View.VISIBLE : View.GONE);
            textButton.setText(expand ? "Hide extracted text" : "Extracted text");
        });

        Button actions = secondaryButton("Receipt actions");
        content.addView(actions, compactButtonParams());
        actions.setOnClickListener(view -> {
            PopupMenu menu = new PopupMenu(this, view);
            menu.getMenu().add("Move category").setOnMenuItemClickListener(item -> {
                showMoveReceiptDialog(receipt.id);
                return true;
            });
            menu.getMenu().add("Add another receipt").setOnMenuItemClickListener(item -> {
                showCamera();
                return true;
            });
            menu.getMenu().add(receipt.archived ? "Restore receipt" : "Archive receipt").setOnMenuItemClickListener(item -> {
                boolean archive = !receipt.archived;
                receiptStore.setReceiptArchived(receipt.id, archive);
                if (archive) showReceiptDetail(receipt.id, true);
                else showCategory(receipt.categoryId);
                return true;
            });
            menu.getMenu().add("Delete receipt").setOnMenuItemClickListener(item -> {
                confirmDeleteReceipt(receipt.id, fromArchiveView || receipt.archived);
                return true;
            });
            menu.show();
        });
    }

    private void addReceiptLines(LinearLayout content, Receipt receipt, String heading,
                                 ReceiptItem.Kind... kinds) {
        List<ReceiptItem.Kind> included = java.util.Arrays.asList(kinds);
        LinearLayout table = card();
        for (ReceiptItem item : receipt.items) {
            if (!included.contains(item.kind)) continue;
            LinearLayout line = row();
            LinearLayout description = new LinearLayout(this);
            description.setOrientation(LinearLayout.VERTICAL);
            description.addView(subtitle(item.name));
            String detail = itemDetails(item, receipt);
            if (!detail.isEmpty()) description.addView(subtitle(detail));
            if (!item.reviewReason.isEmpty()) description.addView(subtitle(item.reviewReason));
            line.addView(description, new LinearLayout.LayoutParams(0, wrap(), 1));
            TextView cost = subtitle(receiptMoney(receipt, item.cost));
            cost.setGravity(Gravity.END);
            line.addView(cost, new LinearLayout.LayoutParams(dp(110), wrap()));
            ScanEvidence source = firstImageEvidence(item);
            if (source != null) {
                line.setOnClickListener(view -> showEvidencePhoto(receipt, source));
                line.setContentDescription(item.name + ", " + receiptMoney(receipt, item.cost) + ", show on receipt");
                installPressFeedback(line);
            }
            table.addView(line, matchWrap());
        }
        if (table.getChildCount() > 0) {
            content.addView(label(heading));
            content.addView(table, matchWrap());
        }
    }

    private String itemDetails(ReceiptItem item, Receipt receipt) {
        List<String> parts = new ArrayList<>();
        if (item.kind != ReceiptItem.Kind.PRODUCT) parts.add(kindLabel(item.kind));
        if (item.quantity != null) {
            String quantity = item.quantity.stripTrailingZeros().toPlainString();
            if (!item.quantityUnit.isEmpty()) quantity += " " + item.quantityUnit;
            if (item.unitPriceMinor != null) quantity += " × " + receiptMoney(receipt, item.unitPriceMinor / 100.0);
            parts.add(quantity);
        }
        if (!item.sku.isEmpty()) parts.add("Article " + item.sku);
        return android.text.TextUtils.join(" · ", parts);
    }

    private static ScanEvidence firstImageEvidence(ReceiptItem item) {
        for (ScanEvidence source : item.evidence) {
            if (source.polygon() != null) return source;
        }
        return null;
    }

    private void addFieldEvidenceButtons(LinearLayout content, Receipt receipt) {
        for (ReceiptExtraction.Field field : new ReceiptExtraction.Field[]{MERCHANT, DATE, TOTAL, CURRENCY}) {
            if (!receipt.scanDetails.issues.containsKey(field)) continue;
            ScanEvidence source = receipt.scanDetails.evidence.get(field);
            if (source != null && source.polygon() != null) {
                String name = field == MERCHANT ? "store" : field == DATE ? "date" : field == TOTAL ? "total" : "currency";
                Button evidence = secondaryButton("Show " + name + " on receipt");
                content.addView(evidence, compactButtonParams());
                evidence.setOnClickListener(view -> showEvidencePhoto(receipt, source));
            }
        }
    }

    private void confirmDeleteReceipt(String receiptId, boolean fromArchiveView) {
        Receipt receipt = receiptStore.getReceipt(receiptId);
        if (receipt == null) {
            if (fromArchiveView) {
                showArchivedReceipts();
            } else {
                showCategories();
            }
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Delete receipt?")
                .setMessage("This removes the receipt and its stored photo.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    receiptStore.deleteReceipt(receiptId);
                    toast("Receipt deleted.");
                    if (fromArchiveView) {
                        showArchivedReceipts();
                    } else {
                        showCategory(receipt.categoryId);
                    }
                })
                .show();
    }

    private void confirmDeleteCategory(String categoryId) {
        Category category = receiptStore.getCategory(categoryId);
        if (category == null) {
            showCategories();
            return;
        }
        int receiptCount = receiptStore.getReceiptsForCategory(categoryId, true).size();
        String message = receiptCount == 0
                ? "This removes the category."
                : "This removes the category, " + receiptCount + " receipts, and their stored photos.";
        new AlertDialog.Builder(this)
                .setTitle("Delete category?")
                .setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    receiptStore.deleteCategory(categoryId);
                    toast("Category deleted.");
                    showCategories();
                })
                .show();
    }

    private void showEditReceipt(String receiptId) {
        Receipt receipt = receiptStore.getReceipt(receiptId);
        if (receipt == null) {
            showCategories();
            return;
        }

        ScrollView scrollView = page("Edit receipt", () -> showReceiptDetail(receiptId));
        LinearLayout content = (LinearLayout) scrollView.getChildAt(0);

        LinearLayout basics = card();
        basics.addView(label("Receipt"));
        if (receipt.isAiExtracted() && needsReview(receipt)) {
            basics.addView(subtitle(reviewNote(receipt)));
            addFieldEvidenceButtons(basics, receipt);
        }

        EditText merchant = input("Merchant");
        merchant.setText(receipt.merchant);
        basics.addView(merchant, matchWrap());
        CheckBox confirmStore = addConfirmation(basics, receipt, MERCHANT, !shouldReplaceText(receipt.merchant), "Store is correct");

        EditText date = input("Date (YYYY-MM-DD)");
        date.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE);
        date.setText(receipt.date);
        basics.addView(date, matchWrap());
        CheckBox confirmDate = addConfirmation(basics, receipt, DATE, !receipt.date.isEmpty(), "Date is correct");

        EditText total = input("Total");
        total.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        total.setText(receipt.total == null ? "" : formatDecimal(receipt.total));
        basics.addView(total, matchWrap());
        CheckBox confirmTotal = addConfirmation(basics, receipt, TOTAL, receipt.total != null, "Total is correct");
        EditText currency = input("Currency (default: " + settingsStore.getCurrencyCode() + ")");
        currency.setText(receipt.scanDetails.currencyCode);
        basics.addView(currency, matchWrap());
        CheckBox confirmCurrency = addConfirmation(basics, receipt, CURRENCY,
                !receipt.scanDetails.currencyCode.isEmpty(), "Currency is correct");

        List<Category> categories = receiptStore.getCategories();
        int[] selectedCategory = {0};
        boolean[] categoryPicked = {false};
        for (int index = 0; index < categories.size(); index++) {
            if (categories.get(index).id.equals(receipt.categoryId)) {
                selectedCategory[0] = index;
            }
        }
        Button categoryButton = iconButtonText(R.drawable.ic_folder, categoryLabel(categories, selectedCategory[0]));
        basics.addView(categoryButton, compactButtonParams());
        categoryButton.setOnClickListener(view -> showReceiptCategoryPicker(categories, selectedCategory,
                categoryButton, () -> categoryPicked[0] = true));
        content.addView(basics, matchWrap());

        LinearLayout itemsCard = card();
        itemsCard.addView(label("Items"));
        LinearLayout itemRows = new LinearLayout(this);
        itemRows.setOrientation(LinearLayout.VERTICAL);
        List<EditItemRow> editRows = new ArrayList<>();
        for (ReceiptItem item : receipt.items) {
            addEditableItemRow(itemRows, editRows, item);
        }
        itemsCard.addView(itemRows, matchWrap());
        Button addItem = iconButtonText(R.drawable.ic_add, "Add item");
        itemsCard.addView(addItem, compactButtonParams());
        addItem.setOnClickListener(view -> addEditableItemRow(itemRows, editRows, new ReceiptItem("", 0)));
        content.addView(itemsCard, matchWrap());

        Button save = primaryButton("Save changes");
        content.addView(save, matchWrap());
        save.setOnClickListener(view -> {
            String merchantValue = merchant.getText().toString().trim();
            String dateValue = date.getText().toString().trim();
            if (!dateValue.isEmpty() && !dateValue.equals(receipt.date) && !ReceiptParser.isIsoDate(dateValue)) {
                date.setError("Use a valid date in YYYY-MM-DD format.");
                return;
            }

            Double totalValue;
            try {
                String value = total.getText().toString().trim();
                totalValue = value.isEmpty() ? null : parseAmount(value);
            } catch (NumberFormatException exception) {
                toast("Total must be a valid number.");
                return;
            }
            String enteredCurrency = currency.getText().toString().trim();
            String currencyValue = ReceiptCurrency.validCode(enteredCurrency);
            if (!enteredCurrency.isEmpty() && currencyValue.isEmpty()) {
                currency.setError("Enter a currency code such as SEK or NOK.");
                return;
            }

            List<ReceiptItem> updatedItems = new ArrayList<>();
            boolean confirmedItem = false;
            boolean rowStructureChanged = false;
            for (EditItemRow row : editRows) {
                if (row.deleted) {
                    rowStructureChanged |= !row.original.name.isEmpty();
                    continue;
                }
                String name = row.name.getText().toString().trim();
                String costText = row.cost.getText().toString().trim();
                if (name.isEmpty() && costText.isEmpty()) {
                    continue;
                }
                if (name.isEmpty()) {
                    toast("Item name cannot be empty.");
                    return;
                }
                try {
                    rowStructureChanged |= row.original.name.isEmpty();
                    double cost = parseAmount(costText);
                    BigDecimal quantity = parseQuantity(row.quantity.getText().toString());
                    Long unitPrice = row.unitPrice.length() == 0 ? null
                            : Math.round(parseAmount(row.unitPrice.getText().toString()) * 100);
                    ReceiptItem edited = row.original.edited(name, cost, row.kind, quantity,
                            quantity == null ? "" : row.quantityUnit.getText().toString().trim(), unitPrice);
                    boolean confirmed = row.confirmed != null && row.confirmed.isChecked();
                    confirmedItem |= confirmed;
                    updatedItems.add(!confirmed && ReceiptRescan.sameItems(Collections.singletonList(edited),
                            Collections.singletonList(row.original)) ? row.original : edited);
                } catch (NumberFormatException exception) {
                    toast("Check the amount, quantity, and unit price for " + name + ".");
                    return;
                }
            }

            String categoryId = receipt.categoryId;
            if (categoryPicked[0] && selectedCategory[0] >= 0 && selectedCategory[0] < categories.size()) {
                categoryId = categories.get(selectedCategory[0]).id;
            }
            Receipt updatedReceipt = new Receipt(
                    receipt.id,
                    categoryId,
                    merchantValue,
                    dateValue,
                    totalValue,
                    receipt.photoPath,
                    updatedItems,
                    receipt.rawText,
                    receipt.createdAt,
                    receipt.archived,
                    receipt.aiScanStatus,
                    receipt.aiScannedAt,
                    receipt.aiScanError
            );
            updatedReceipt.scanDetails = receipt.scanDetails.copy();
            if (!merchantValue.equals(receipt.merchant)) updatedReceipt.scanDetails.edited(MERCHANT);
            else if (checked(confirmStore)) updatedReceipt.scanDetails.confirmed(MERCHANT);
            if (!dateValue.equals(receipt.date) || checked(confirmDate)) updatedReceipt.scanDetails.edited(DATE);
            if (!Objects.equals(totalValue, receipt.total) || checked(confirmTotal)) updatedReceipt.scanDetails.edited(TOTAL);
            if (!currencyValue.equals(receipt.scanDetails.currencyCode) || checked(confirmCurrency)) {
                updatedReceipt.scanDetails.currencyCode = currencyValue;
                updatedReceipt.scanDetails.edited(CURRENCY);
            }
            if (rowStructureChanged || (updatedReceipt.scanDetails.origin(ITEMS) != ReceiptScanDetails.Origin.SCAN
                    && (confirmedItem || !ReceiptRescan.sameItems(receipt.items, updatedItems)))) {
                updatedReceipt.scanDetails.edited(ITEMS);
            } else if (confirmedItem || !ReceiptRescan.sameItems(receipt.items, updatedItems)) {
                updatedReceipt.scanDetails.issues.remove(ITEMS);
            }
            updatedReceipt.itemsNeedReview = !ReceiptRescan.reconciles(updatedReceipt)
                    || updatedReceipt.scanDetails.issues.containsKey(ITEMS);
            if (categoryPicked[0]) updatedReceipt.scanDetails.suggestedCategory = false;
            receiptStore.updateReceipt(updatedReceipt);
            if (categoryPicked[0]) {
                settingsStore.rememberCategory(updatedReceipt.scanDetails.merchantId, merchantValue, categoryId);
            }
            toast("Receipt updated.");
            showReceiptDetail(receiptId);
        });
    }

    private CheckBox addConfirmation(LinearLayout container, Receipt receipt, ReceiptExtraction.Field field,
                                     boolean present, String text) {
        if (!present || !receipt.scanDetails.issues.containsKey(field)) return null;
        CheckBox confirmation = new CheckBox(this);
        confirmation.setText(text);
        confirmation.setTextColor(palette.text);
        container.addView(confirmation, matchWrap());
        return confirmation;
    }

    private static boolean checked(CheckBox checkBox) {
        return checkBox != null && checkBox.isChecked();
    }

    private void confirmScanAllUnscanned() {
        List<Receipt> unscannedReceipts = receiptStore.getUnscannedReceipts();
        if (unscannedReceipts.isEmpty()) {
            toast("No unscanned receipts.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Scan all unscanned receipts?")
                .setMessage("Read " + unscannedReceipts.size() + " stored receipt photos on this device and fill in missing details.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Scan", (dialog, which) -> scanAllUnscanned())
                .show();
    }

    private void scanAllUnscanned() {
        List<Receipt> pending = receiptStore.getUnscannedReceipts();
        ScanSession session = beginScan(null, null, false, this::showCategories);
        if (session != null) scanNext(pending, 0, 0, 0, session);
    }

    private void scanNext(List<Receipt> pending, int index, int failed, int review, ScanSession session) {
        if (activeScan != session) return;
        if (index == pending.size()) {
            if (!finishScan(session)) return;
            toast("Scan complete: " + (index - failed) + " updated"
                    + (review > 0 ? ", " + review + " to review" : "")
                    + (failed > 0 ? ", " + failed + " failed" : "") + ".");
            showCategories();
            return;
        }
        Receipt receipt = pending.get(index);
        session.prefix = (index + 1) + " of " + pending.size() + " · ";
        readSavedReceipt(receipt, session, scan -> {
            if (receiptStore.getReceipt(receipt.id) != receipt) {
                scanNext(pending, index + 1, failed + 1, review, session);
                return;
            }
            Receipt updated = applyRescan(receipt, scan, ReceiptRescan.Mode.FILL_MISSING);
            scanNext(pending, index + 1, failed + (updated == null ? 1 : 0),
                    review + (updated != null && needsReview(updated) ? 1 : 0), session);
        }, failure -> {
            markReceiptScanFailed(receipt, failure);
            scanNext(pending, index + 1, failed + 1, review, session);
        });
    }

    private void scanReceipt(String receiptId, boolean fromArchiveView) {
        Receipt saved = receiptStore.getReceipt(receiptId);
        if (saved == null || !hasPhoto(saved)) return;
        Runnable back = () -> showReceiptDetail(receiptId, fromArchiveView);
        ScanSession session = beginScan(receiptId, null, fromArchiveView, back);
        if (session == null) return;
        readSavedReceipt(saved, session, scan -> {
            if (!finishScan(session)) return;
            if (receiptStore.getReceipt(receiptId) != saved) {
                back.run();
                return;
            }
            Receipt safe = ReceiptRescan.merge(saved, scan, ReceiptRescan.Mode.IMPROVE, System.currentTimeMillis());
            Receipt proposal = ReceiptRescan.merge(saved, scan, ReceiptRescan.Mode.ACCEPT_LEGACY, System.currentTimeMillis());
            String changes = describeChanges(safe, proposal, 5);
            if (changes.isEmpty()) {
                applyRescan(saved, scan, ReceiptRescan.Mode.IMPROVE);
                back.run();
                return;
            }
            back.run();
            new AlertDialog.Builder(this)
                    .setTitle("Apply changes from this scan?")
                    .setMessage(changes)
                    .setPositiveButton("Apply changes", (dialog, which) -> {
                        if (receiptStore.getReceipt(receiptId) == saved) {
                            applyRescan(saved, scan, ReceiptRescan.Mode.ACCEPT_LEGACY);
                        }
                        back.run();
                    })
                    .setNegativeButton("Keep saved details", (dialog, which) -> {
                        if (receiptStore.getReceipt(receiptId) == saved) {
                            applyRescan(saved, scan, ReceiptRescan.Mode.IMPROVE);
                        }
                        back.run();
                    })
                    .show();
        }, failure -> {
            if (!finishScan(session)) return;
            markReceiptScanFailed(saved, failure);
            toast("Scan failed: " + failure.getMessage());
            back.run();
        });
    }

    private void readSavedReceipt(Receipt receipt, ScanSession session, Consumer<ReceiptExtraction> success,
                                  Consumer<Exception> failed) {
        receiptExecutor.execute(() -> {
            if (session.cancelled) return;
            try {
                ReceiptExtraction scan = receiptScanner.scan(new File(receipt.photoPath), Locale.getDefault(), session);
                runOnUiThread(() -> {
                    if (activeScan == session) success.accept(scan);
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    if (activeScan == session) failed.accept(exception);
                });
            }
        });
    }

    private Receipt applyRescan(Receipt receipt, ReceiptExtraction scan, ReceiptRescan.Mode mode) {
        Receipt updated = ReceiptRescan.merge(receipt, scan, mode, System.currentTimeMillis());
        if (updated.scanDetails.suggestedCategory || receiptStore.getCategory(updated.categoryId) == null) {
            updated.categoryId = resolveCategoryId(updated.scanDetails.merchantId, updated.merchant, updated.items);
            updated.scanDetails.suggestedCategory = rememberedCategory(updated.scanDetails.merchantId, updated.merchant) == null;
        }
        try {
            receiptStore.replaceScannedReceipt(receipt, updated);
            return updated;
        } catch (java.io.IOException failure) {
            toast("Could not save the new scan.");
            return null;
        }
    }

    private String describeChanges(Receipt saved, Receipt proposed, int itemLimit) {
        List<String> changes = new ArrayList<>();
        if (!saved.merchant.equals(proposed.merchant)) changes.add("Store: " + saved.merchant + " → " + proposed.merchant);
        if (!saved.date.equals(proposed.date)) changes.add("Date: " + saved.date + " → " + proposed.date);
        if (!Objects.equals(saved.total, proposed.total)) changes.add("Total: "
                + money(saved.total, currencyFor(saved)) + " → " + money(proposed.total, currencyFor(proposed)));
        if (!currencyFor(saved).equals(currencyFor(proposed))) {
            changes.add("Currency: " + currencyFor(saved) + " → " + currencyFor(proposed));
        }
        if (!ReceiptRescan.sameItems(saved.items, proposed.items)) {
            changes.add("Item details: " + saved.items.size() + " saved lines → " + proposed.items.size() + " scanned lines");
            for (int i = 0; i < Math.min(itemLimit, proposed.items.size()); i++) {
                ReceiptItem item = proposed.items.get(i);
                changes.add(item.name + " · " + money(item.cost, currencyFor(proposed)));
            }
            if (proposed.items.size() > itemLimit) changes.add("…");
        }
        return android.text.TextUtils.join("\n", changes);
    }

    private void cancelAiCall() {
        if (activeAiCall != null) activeAiCall.cancel();
        activeAiCall = null;
    }

    private boolean hasNetwork() {
        android.net.ConnectivityManager manager = getSystemService(android.net.ConnectivityManager.class);
        return manager != null && manager.getActiveNetwork() != null;
    }

    private void checkWithAi(Receipt saved, Button button, TextView status, boolean archived) {
        AiConnection connection = aiConnection;
        ReceiptAiRows rows = new ReceiptAiRows(saved.rawText);
        status.setVisibility(View.VISIBLE);
        if (!hasNetwork()) {
            status.setText("Offline. You can scan again on this device or check with your provider when connected.");
            return;
        }
        if (rows.lines.isEmpty()) {
            status.setText("There is no readable receipt text to send.");
            return;
        }
        okhttp3.Call call;
        try {
            if (aiClient == null) aiClient = new ReceiptAiClient(this);
            call = aiClient.newCall(connection, rows);
        } catch (Exception invalid) {
            status.setText("Could not start the check. Review the connection in Settings.");
            return;
        }
        cancelAiCall();
        activeAiCall = call;
        Runnable retry = () -> {
            button.setText("Check with " + connection.provider.label);
            button.setOnClickListener(v -> checkWithAi(saved, button, status, archived));
        };
        status.setText("Checking receipt text with " + connection.provider.label + "…");
        button.setText("Cancel AI check");
        button.setOnClickListener(v -> {
            cancelAiCall();
            status.setText("AI check canceled.");
            retry.run();
        });
        call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call request, java.io.IOException error) {
                failed("Could not reach the provider in time. Check your connection and try again.");
            }
            @Override public void onResponse(okhttp3.Call request, okhttp3.Response response) {
                org.json.JSONObject selection;
                try (response) {
                    selection = ReceiptAiClient.read(response, connection.provider);
                } catch (java.io.IOException error) {
                    // Network exceptions can contain endpoint details. Display only our known status messages.
                    failed(ReceiptAiClient.statusMessage(response.code()));
                    return;
                } catch (org.json.JSONException invalid) {
                    failed("The provider returned an unreadable reply.");
                    return;
                }
                runOnUiThread(() -> {
                    if (activeAiCall != call || receiptStore.getReceipt(saved.id) != saved) return;
                    activeAiCall = null;
                    retry.run();
                    try {
                        Receipt proposed = rows.propose(saved, selection, Locale.getDefault());
                        showAiSuggestions(saved, proposed, archived, button, status, retry);
                    } catch (org.json.JSONException invalid) {
                        status.setText("The provider selected rows that could not be verified.");
                    }
                });
            }
            private void failed(String reason) {
                runOnUiThread(() -> {
                    if (activeAiCall != call) return;
                    activeAiCall = null;
                    status.setText(reason);
                    retry.run();
                });
            }
        });
    }

    private void showAiSuggestions(Receipt saved, Receipt proposed, boolean archived, Button button,
                                   TextView status, Runnable retry) {
        String changes = describeChanges(saved, proposed, Integer.MAX_VALUE);
        if (changes.isEmpty()) {
            status.setText("No supported changes found in the receipt text.");
            return;
        }
        Category category = receiptStore.getCategory(saved.categoryId);
        boolean categorize = proposed.scanDetails.suggestedCategory || category == null;
        if (categorize) {
            String name = scanCategoryName(proposed.scanDetails.merchantId, proposed.merchant, proposed.items);
            if (category == null || !category.name.equalsIgnoreCase(name)) changes += "\nCategory: " + name;
        }
        String preview = changes;
        status.setVisibility(View.GONE);
        button.setText("Review AI suggestions");
        button.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Apply these receipt changes?").setMessage(preview)
                .setNegativeButton("Keep receipt", (d, w) -> retry.run())
                .setPositiveButton("Apply", (d, w) -> {
                    if (receiptStore.getReceipt(saved.id) != saved) return;
                    if (categorize) {
                        proposed.categoryId = resolveCategoryId(proposed.scanDetails.merchantId, proposed.merchant, proposed.items);
                        proposed.scanDetails.suggestedCategory = rememberedCategory(proposed.scanDetails.merchantId, proposed.merchant) == null;
                    }
                    try {
                        receiptStore.replaceScannedReceipt(saved, proposed);
                        showReceiptDetail(saved.id, archived);
                    } catch (java.io.IOException failure) {
                        toast("Could not save the suggested changes.");
                    }
                }).show());
    }

    private void markReceiptScanFailed(Receipt receipt, Exception exception) {
        if (receipt.isAiExtracted() || receiptStore.getReceipt(receipt.id) != receipt) return;
        receipt.aiScanStatus = Receipt.AI_SCAN_FAILED;
        receipt.aiScanError = exception.getMessage();
        receiptStore.updateReceipt(receipt);
    }

    private static boolean hasPhoto(Receipt receipt) {
        return receipt.photoPath != null && new File(receipt.photoPath).isFile();
    }

    private ScanSession beginScan(String receiptId, String capturePath, boolean archived, Runnable back) {
        if (activeScan != null) return null;
        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER);
        loading.setBackgroundColor(palette.surface);
        loading.setPadding(dp(24), dp(24), dp(24), dp(24));
        TextView status = subtitle("Preparing receipt…");
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button useReading = secondaryButton("Use current reading");
        useReading.setVisibility(View.GONE);
        ScanSession session = new ScanSession(receiptId, capturePath, archived, status, useReading);
        useReading.setOnClickListener(v -> {
            session.useReading = true;
            useReading.setEnabled(false);
        });
        activeScan = session;
        Runnable cancelScan = () -> {
            session.cancelled = true;
            if (activeScan == session) {
                activeScan = null;
                back.run();
            }
        };
        currentBackAction = cancelScan;
        loading.addView(new ProgressBar(this));
        loading.addView(status, matchWrap());
        loading.addView(useReading, compactButtonParams());
        Button cancel = secondaryButton("Cancel scan");
        cancel.setOnClickListener(view -> cancelScan.run());
        loading.addView(cancel, compactButtonParams());
        transitionRootView(loading, palette.surface);
        return session;
    }

    private boolean finishScan(ScanSession session) {
        if (activeScan != session || session.cancelled || isFinishing() || isDestroyed()) return false;
        activeScan = null;
        return true;
    }

    private final class ScanSession implements LocalReceiptScanner.Control {
        final String receiptId;
        final String capturePath;
        final boolean archived;
        final TextView status;
        final Button accept;
        final boolean quickForAi;
        volatile boolean useReading;
        volatile boolean cancelled;
        volatile String prefix = "";

        ScanSession(String receiptId, String capturePath, boolean archived, TextView status, Button accept) {
            this.receiptId = receiptId;
            this.capturePath = capturePath;
            this.archived = archived;
            this.status = status;
            this.accept = accept;
            quickForAi = capturePath != null && aiConnection.provider != AiConnection.Provider.OFFLINE && hasNetwork();
        }

        @Override public boolean useCurrentReading() { return useReading; }

        @Override public void onReadingReady(ReceiptExtraction first) {
            if (quickForAi) {
                useReading = true;
                return;
            }
            if (receiptId == null && capturePath == null) return;
            runOnUiThread(() -> {
                if (activeScan != this || cancelled) return;
                String summary = first.merchant;
                if (first.total != null) {
                    if (!summary.isEmpty()) summary += " · ";
                    summary += money(first.total, ReceiptCurrency.effective(first.currencyCode, settingsStore.getCurrencyCode()));
                }
                accept.setText(summary.isEmpty() ? "Use current reading" : "Use current reading\n" + summary);
                accept.setVisibility(View.VISIBLE);
            });
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void onProgress(LocalReceiptScanner.Stage stage) {
            String message = switch (stage) {
                case PREPARING -> "Preparing receipt…";
                case READING -> "Reading receipt…";
                case CHECKING -> "Checking receipt details…";
                case RECOVERING -> "Rereading unclear text…";
            };
            String display = prefix + message;
            runOnUiThread(() -> {
                if (activeScan == this && !cancelled) status.setText(display);
            });
        }
    }

    private boolean shouldReplaceText(String value) {
        return ReceiptRescan.isMissingMerchant(value);
    }

    private boolean needsReview(Receipt receipt) {
        return shouldReplaceText(receipt.merchant) || receipt.date.isEmpty()
                || receipt.total == null || receipt.itemsNeedReview || !receipt.scanDetails.issues.isEmpty()
                || hasItemReview(receipt);
    }

    private static boolean hasItemReview(Receipt receipt) {
        for (ReceiptItem item : receipt.items) if (!item.reviewReason.isEmpty()) return true;
        return false;
    }

    private String reviewNote(Receipt receipt) {
        List<String> missing = new ArrayList<>();
        if (shouldReplaceText(receipt.merchant)) missing.add("store");
        if (receipt.date.isEmpty()) missing.add("date");
        if (receipt.total == null) missing.add("total");
        String note = missing.isEmpty() ? "" : "Could not confirm: " + android.text.TextUtils.join(", ", missing) + ".";
        List<String> issues = new ArrayList<>();
        if (!note.isEmpty()) issues.add(note);
        for (Map.Entry<ReceiptExtraction.Field, String> issue : receipt.scanDetails.issues.entrySet()) {
            if ((issue.getKey() == MERCHANT && shouldReplaceText(receipt.merchant))
                    || (issue.getKey() == DATE && receipt.date.isEmpty())
                    || (issue.getKey() == TOTAL && receipt.total == null)) continue;
            if (issue.getKey() == ITEMS && receipt.total != null && receipt.itemsNeedReview
                    && issue.getValue().equals(ReceiptParser.LINE_SUM_MISMATCH)) {
                Long sum = ReceiptRescan.chargedSum(receipt.items);
                if (sum != null && sum != Math.round(receipt.total * 100)) {
                    issues.add("Items add up to " + receiptMoney(receipt, sum / 100.0)
                            + "; receipt total is " + receiptMoney(receipt, receipt.total) + ".");
                    continue;
                }
            }
            issues.add(issue.getValue());
        }
        if (receipt.itemsNeedReview && !receipt.scanDetails.issues.containsKey(ITEMS)) {
            issues.add("Check the items and prices against the photo.");
        } else if (hasItemReview(receipt) && !receipt.scanDetails.issues.containsKey(ITEMS)) {
            issues.add("Check the marked lines.");
        }
        return android.text.TextUtils.join("\n", issues);
    }

    private String scanLabel(Receipt receipt) {
        if (Receipt.AI_SCAN_EXTRACTED.equals(receipt.aiScanStatus)) {
            return needsReview(receipt) ? "Review scan" : "Scanned";
        }
        if (Receipt.AI_SCAN_FAILED.equals(receipt.aiScanStatus)) {
            return "Scan failed";
        }
        return "Manual receipt";
    }

    private void addEditableItemRow(LinearLayout container, List<EditItemRow> editRows, ReceiptItem original) {
        LinearLayout itemRow = new LinearLayout(this);
        itemRow.setOrientation(LinearLayout.VERTICAL);
        itemRow.setPadding(0, dp(6), 0, dp(10));

        EditText name = input("Item name");
        name.setText(original.name);
        itemRow.addView(name, matchWrap());

        LinearLayout costRow = row();
        EditText cost = input("Line amount");
        cost.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        if (!original.name.isEmpty()) cost.setText(formatDecimal(original.cost));
        costRow.addView(cost, new LinearLayout.LayoutParams(0, dp(52), 1));

        ImageButton delete = toolbarIconButton(R.drawable.ic_close);
        delete.setContentDescription("Remove item");
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(dp(52), dp(52));
        deleteParams.leftMargin = dp(8);
        costRow.addView(delete, deleteParams);
        itemRow.addView(costRow, matchWrap());

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        EditText quantity = input("Quantity");
        quantity.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (original.quantity != null) quantity.setText(original.quantity.toPlainString());
        EditText unit = input("Quantity unit");
        unit.setText(original.quantityUnit);
        EditText unitPrice = input("Unit price");
        unitPrice.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (original.unitPriceMinor != null) unitPrice.setText(formatDecimal(original.unitPriceMinor / 100.0));
        EditItemRow editRow = new EditItemRow(original, name, cost, quantity, unit, unitPrice);
        if (!original.reviewReason.isEmpty()) {
            itemRow.addView(subtitle(original.reviewReason));
            editRow.confirmed = new CheckBox(this);
            editRow.confirmed.setText("Line is correct");
            editRow.confirmed.setTextColor(palette.text);
            itemRow.addView(editRow.confirmed, matchWrap());
        }
        Button toggle = secondaryButton(kindLabel(original.kind) + " details");
        itemRow.addView(toggle, compactButtonParams());
        details.setVisibility(View.GONE);
        toggle.setOnClickListener(view -> details.setVisibility(details.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
        Button type = secondaryButton(kindLabel(original.kind));
        type.setOnClickListener(view -> {
            ReceiptItem.Kind[] kinds = ReceiptItem.Kind.values();
            String[] names = new String[kinds.length];
            for (int i = 0; i < kinds.length; i++) names[i] = kindLabel(kinds[i]);
            new AlertDialog.Builder(this).setTitle("Line type").setItems(names, (dialog, which) -> {
                editRow.kind = kinds[which];
                type.setText(names[which]);
                toggle.setText(names[which] + " details");
            }).show();
        });
        details.addView(type, compactButtonParams());
        details.addView(quantity, matchWrap());
        details.addView(unit, matchWrap());
        details.addView(unitPrice, matchWrap());
        itemRow.addView(details, matchWrap());
        editRows.add(editRow);
        delete.setOnClickListener(view -> {
            editRow.deleted = true;
            container.removeView(itemRow);
        });
        container.addView(itemRow, matchWrap());
    }

    private static String kindLabel(ReceiptItem.Kind kind) {
        return switch (kind) {
            case PRODUCT -> "Product";
            case RETURN -> "Return";
            case DEPOSIT -> "Deposit";
            case DISCOUNT -> "Discount";
            case ROUNDING -> "Rounding";
            case TAX -> "Tax";
            case FEE -> "Fee";
            case PAYMENT -> "Payment";
            case INFORMATION -> "Information";
        };
    }

    private static BigDecimal parseQuantity(String input) {
        String normalized = input.trim().replace(',', '.');
        if (normalized.isEmpty()) return null;
        BigDecimal value = new BigDecimal(normalized);
        if (value.precision() > 12 || Math.abs((long) value.scale()) > 6) {
            throw new NumberFormatException("Quantity out of range");
        }
        return value;
    }

    private String categoryLabel(List<Category> categories, int selectedIndex) {
        if (selectedIndex >= 0 && selectedIndex < categories.size()) {
            Category category = categories.get(selectedIndex);
            return category.icon + " " + category.name;
        }
        return "Choose category";
    }

    private void showReceiptCategoryPicker(List<Category> categories, int[] selectedIndex, Button categoryButton,
                                           Runnable picked) {
        String[] names = new String[categories.size()];
        for (int index = 0; index < categories.size(); index++) {
            names[index] = categories.get(index).icon + " " + categories.get(index).name;
        }
        new AlertDialog.Builder(this)
                .setTitle("Category")
                .setItems(names, (dialog, which) -> {
                    selectedIndex[0] = which;
                    picked.run();
                    categoryButton.setText(categoryLabel(categories, selectedIndex[0]));
                    dialog.dismiss();
                })
                .show();
    }

    private void addMonthlySummaryDashboard(LinearLayout content) {
        String currentMonth = monthKey(0);
        String previousMonth = monthKey(-1);
        List<Receipt> monthReceipts = receiptsForMonth(currentMonth);
        Map<String, Double> currentTotals = spendingByCurrency(monthReceipts, DateFilter.all());
        Map<String, Double> previousTotals = spendingByCurrency(receiptsForMonth(previousMonth), DateFilter.all());

        LinearLayout summary = card();
        LinearLayout header = row();
        header.setPadding(0, 0, 0, dp(2));
        installPressFeedback(header);

        LinearLayout headerCopy = new LinearLayout(this);
        headerCopy.setOrientation(LinearLayout.VERTICAL);
        TextView heading = label("Monthly summary");
        heading.setPadding(0, 0, 0, dp(4));
        headerCopy.addView(heading);
        TextView range = subtitle(monthLabel(0) + " compared with " + monthLabel(-1));
        range.setTextSize(14);
        range.setPadding(0, 0, 0, 0);
        headerCopy.addView(range);
        header.addView(headerCopy, new LinearLayout.LayoutParams(0, wrap(), 1));

        TextView toggle = subtitle("Show");
        toggle.setTextColor(palette.accent);
        toggle.setTextSize(14);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackground(rounded(palette.chip, dp(999)));
        toggle.setPadding(dp(14), dp(8), dp(14), dp(8));
        header.addView(toggle, new LinearLayout.LayoutParams(wrap(), wrap()));
        summary.addView(header, matchWrap());

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setVisibility(View.GONE);
        details.setAlpha(0f);

        LinearLayout totals = row();
        totals.setGravity(Gravity.CENTER_VERTICAL);
        totals.addView(summaryMetric("This month", formatTotals(currentTotals)), new LinearLayout.LayoutParams(0, wrap(), 1));
        LinearLayout.LayoutParams previousParams = new LinearLayout.LayoutParams(0, wrap(), 1);
        previousParams.leftMargin = dp(10);
        totals.addView(summaryMetric("Last month", formatTotals(previousTotals)), previousParams);
        details.addView(totals, matchWrap());

        java.util.Set<String> codes = new java.util.TreeSet<>(currentTotals.keySet());
        codes.addAll(previousTotals.keySet());
        for (String code : codes) {
            double difference = currentTotals.getOrDefault(code, 0.0) - previousTotals.getOrDefault(code, 0.0);
            String differenceText = (difference >= 0 ? "+" : "") + money(difference, code);
            TextView change = chip("Difference: " + differenceText);
            change.setTextColor(difference > 0 ? palette.accent : palette.muted);
            details.addView(change);
        }
        List<Receipt> comparisonReceipts = monthReceipts.isEmpty() ? receiptStore.getReceipts() : monthReceipts;
        boolean usingAllTimeFallback = monthReceipts.isEmpty() && !comparisonReceipts.isEmpty();

        addTopCategories(details, comparisonReceipts, usingAllTimeFallback);
        addBiggestPurchases(details, comparisonReceipts, usingAllTimeFallback);
        addRecentReceipts(details);

        if (receiptStore.getReceipts().isEmpty()) {
            details.addView(subtitle("Add a receipt to start seeing monthly totals, category trends, and recent activity."));
        }

        summary.addView(details, matchWrap());
        final boolean[] expanded = {false};
        header.setOnClickListener(view -> {
            expanded[0] = !expanded[0];
            setMonthlySummaryExpanded(details, toggle, expanded[0]);
        });

        content.addView(summary, matchWrap());
    }

    private void setMonthlySummaryExpanded(LinearLayout details, TextView toggle, boolean expanded) {
        toggle.setText(expanded ? "Hide" : "Show");
        toggle.animate()
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(60)
                .withEndAction(() -> toggle.animate().scaleX(1f).scaleY(1f).setDuration(100).start())
                .start();

        if (expanded) {
            View parent = (View) details.getParent();
            int availableWidth = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            if (availableWidth <= 0) {
                details.post(() -> setMonthlySummaryExpanded(details, toggle, true));
                return;
            }

            details.setVisibility(View.VISIBLE);
            details.setAlpha(0f);
            details.setTranslationY(-dp(6));
            details.measure(
                    View.MeasureSpec.makeMeasureSpec(availableWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            );
            int targetHeight = details.getMeasuredHeight();
            ViewGroup.LayoutParams params = details.getLayoutParams();
            params.height = 0;
            details.setLayoutParams(params);

            ValueAnimator animator = ValueAnimator.ofInt(0, targetHeight);
            animator.setDuration(220);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(animation -> {
                params.height = (int) animation.getAnimatedValue();
                details.setLayoutParams(params);
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    details.setLayoutParams(params);
                }
            });
            animator.start();
            details.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
            return;
        }

        int startHeight = details.getHeight();
        ViewGroup.LayoutParams params = details.getLayoutParams();
        params.height = startHeight;
        details.setLayoutParams(params);

        ValueAnimator animator = ValueAnimator.ofInt(startHeight, 0);
        animator.setDuration(180);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            params.height = (int) animation.getAnimatedValue();
            details.setLayoutParams(params);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                details.setVisibility(View.GONE);
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                details.setLayoutParams(params);
            }
        });
        animator.start();
        details.animate()
                .alpha(0f)
                .translationY(-dp(6))
                .setDuration(120)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private LinearLayout summaryMetric(String caption, String value) {
        LinearLayout metric = new LinearLayout(this);
        metric.setOrientation(LinearLayout.VERTICAL);
        metric.setPadding(dp(12), dp(10), dp(12), dp(10));
        metric.setBackground(rounded(palette.chip, dp(16)));

        TextView captionView = subtitle(caption);
        captionView.setTextSize(13);
        captionView.setPadding(0, 0, 0, dp(4));
        metric.addView(captionView);

        TextView valueView = title(value);
        valueView.setTextSize(20);
        metric.addView(valueView);
        return metric;
    }

    private void addTopCategories(LinearLayout summary, List<Receipt> receipts, boolean usingAllTimeFallback) {
        summary.addView(label("Top categories"));
        if (receipts.isEmpty()) {
            summary.addView(subtitle("No category spending yet."));
            return;
        }

        Map<String, Map<String, Double>> totals = new java.util.TreeMap<>();
        for (Receipt receipt : receipts) {
            if (hasSummaryAmount(receipt)) totals.computeIfAbsent(currencyFor(receipt), code -> new HashMap<>())
                    .merge(receipt.categoryId, receipt.totalForSummaries(), Double::sum);
        }
        if (totals.isEmpty()) summary.addView(subtitle("No category spending yet."));
        for (Map.Entry<String, Map<String, Double>> group : totals.entrySet()) {
            if (totals.size() > 1) summary.addView(subtitle(group.getKey()));
            List<Map.Entry<String, Double>> ranked = new ArrayList<>(group.getValue().entrySet());
            ranked.sort((left, right) -> Double.compare(right.getValue(), left.getValue()));
            double max = ranked.get(0).getValue();
            for (int index = 0; index < Math.min(3, ranked.size()); index++) {
                Map.Entry<String, Double> entry = ranked.get(index);
                Category category = receiptStore.getCategory(entry.getKey());
                String name = category == null ? "Uncategorized" : category.icon + " " + category.name;
                summary.addView(categorySpendRow(name, entry.getValue(), max, group.getKey()), matchWrap());
            }
        }
        if (usingAllTimeFallback) {
            summary.addView(subtitle("No receipts this month yet, so this uses all-time category totals."));
        }
    }

    private LinearLayout categorySpendRow(String name, double total, double max, String code) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, dp(4), 0, dp(6));

        LinearLayout header = row();
        header.setPadding(0, 0, 0, dp(4));
        TextView nameView = subtitle(name);
        nameView.setTextColor(palette.text);
        header.addView(nameView, new LinearLayout.LayoutParams(0, wrap(), 1));
        TextView totalView = subtitle(money(total, code));
        totalView.setGravity(Gravity.END);
        header.addView(totalView, new LinearLayout.LayoutParams(dp(116), wrap()));
        container.addView(header, matchWrap());

        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(rounded(palette.iconWell, dp(999)));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(match(), dp(8));
        container.addView(track, trackParams);

        View fill = new View(this);
        fill.setBackground(rounded(palette.accent, dp(999)));
        int fillWeight = max <= 0 ? 1 : Math.max(1, (int) Math.round((total / max) * 100));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(8), fillWeight));
        track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(8), Math.max(0, 100 - fillWeight)));
        return container;
    }

    private void addBiggestPurchases(LinearLayout summary, List<Receipt> receipts, boolean usingAllTimeFallback) {
        summary.addView(label("Biggest purchases"));
        Map<String, List<Receipt>> groups = new java.util.TreeMap<>();
        for (Receipt receipt : receipts) {
            if (hasSummaryAmount(receipt)) {
                groups.computeIfAbsent(currencyFor(receipt), code -> new ArrayList<>()).add(receipt);
            }
        }
        if (groups.isEmpty()) {
            summary.addView(subtitle("No purchases to rank yet."));
            return;
        }

        for (Map.Entry<String, List<Receipt>> group : groups.entrySet()) {
            if (groups.size() > 1) summary.addView(subtitle(group.getKey()));
            List<Receipt> ranked = group.getValue();
            ranked.sort((left, right) -> Double.compare(right.total, left.total));
            for (int index = 0; index < Math.min(3, ranked.size()); index++) {
                Receipt receipt = ranked.get(index);
                LinearLayout entry = compactReceiptEntry(receipt);
                entry.setOnClickListener(view -> showReceiptDetail(receipt.id));
                summary.addView(entry);
                animateListItem(entry, index);
            }
        }
        if (usingAllTimeFallback) {
            summary.addView(subtitle("No receipts this month yet, so this shows your biggest saved purchases."));
        }
    }

    private void addRecentReceipts(LinearLayout summary) {
        summary.addView(label("Recent receipts"));
        List<Receipt> recent = receiptStore.getReceipts();
        if (recent.isEmpty()) {
            summary.addView(subtitle("Recent receipts will appear here as soon as you save one."));
            return;
        }

        int shown = Math.min(3, recent.size());
        for (int index = 0; index < shown; index++) {
            Receipt receipt = recent.get(index);
            LinearLayout entry = compactReceiptEntry(receipt);
            entry.setOnClickListener(view -> showReceiptDetail(receipt.id));
            summary.addView(entry);
            animateListItem(entry, index);
        }
    }

    private LinearLayout compactReceiptEntry(Receipt receipt) {
        LinearLayout entry = row();
        entry.setPadding(dp(10), dp(8), dp(10), dp(8));
        entry.setBackground(withRipple(roundedStroke(palette.input, dp(14), palette.stroke, 1)));
        installPressFeedback(entry);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(8);
        entry.setLayoutParams(params);

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView merchant = title(receipt.merchant == null || receipt.merchant.trim().isEmpty() ? "Receipt" : receipt.merchant);
        merchant.setTextSize(17);
        Category category = receiptStore.getCategory(receipt.categoryId);
        String detail = (receipt.date.isEmpty() ? "Date missing" : receipt.date) + " · "
                + (category == null ? "Uncategorized" : category.name);
        TextView meta = subtitle(detail);
        meta.setTextSize(14);
        copy.addView(merchant);
        copy.addView(meta);
        entry.addView(copy, new LinearLayout.LayoutParams(0, wrap(), 1));

        TextView total = title(receiptMoney(receipt, receipt.total));
        total.setGravity(Gravity.END);
        total.setTextSize(17);
        entry.addView(total, new LinearLayout.LayoutParams(dp(116), wrap()));
        return entry;
    }

    private List<Receipt> receiptsForMonth(String yyyyMm) {
        List<Receipt> matches = new ArrayList<>();
        for (Receipt receipt : receiptStore.getReceipts()) {
            if (dateMatchesMonth(receipt.date, yyyyMm)) {
                matches.add(receipt);
            }
        }
        return matches;
    }

    private boolean dateMatchesMonth(String date, String yyyyMm) {
        return date != null && date.length() >= 7 && date.startsWith(yyyyMm);
    }

    private String monthKey(int offsetMonths) {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.MONTH, offsetMonths);
        return new SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(calendar.getTime());
    }

    private String monthLabel(int offsetMonths) {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.MONTH, offsetMonths);
        return new SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(calendar.getTime());
    }

    private LinearLayout receiptEntry(Receipt receipt) {
        LinearLayout entry = row();
        entry.setBackground(withRipple(roundedStroke(palette.panel, dp(16), palette.stroke, 1)));
        installPressFeedback(entry);
        entry.setPadding(dp(10), dp(10), dp(12), dp(10));
        entry.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(14);
        entry.setLayoutParams(params);

        ImageView thumb = new ImageView(this);
        loadPhoto(thumb, new File(receipt.photoPath), 72, 72, ImageView.ScaleType.CENTER_CROP);
        entry.addView(thumb, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView date = title(receipt.date.isEmpty() ? "Date missing" : receipt.date);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(0, wrap(), 1);
        dateParams.leftMargin = dp(14);
        entry.addView(date, dateParams);

        TextView total = title(receiptMoney(receipt, receipt.total));
        total.setGravity(Gravity.END);
        total.setTextSize(18);
        entry.addView(total, new LinearLayout.LayoutParams(dp(120), wrap()));
        return entry;
    }

    private void renderStorageSearchResults(String query, LinearLayout resultsContainer, LinearLayout categoryList) {
        resultsContainer.removeAllViews();
        String trimmedQuery = query == null ? "" : query.trim();
        if (trimmedQuery.isEmpty()) {
            categoryList.setVisibility(View.VISIBLE);
            resultsContainer.setVisibility(View.GONE);
            return;
        }

        categoryList.setVisibility(View.GONE);
        resultsContainer.setVisibility(View.VISIBLE);
        List<Receipt> results = searchReceipts(trimmedQuery);
        resultsContainer.addView(label("Search results"));
        if (results.isEmpty()) {
            resultsContainer.addView(subtitle("No matching receipts."));
            return;
        }

        int resultIndex = 0;
        for (Receipt receipt : results) {
            LinearLayout entry = receiptEntry(receipt);
            entry.setOnClickListener(view -> showReceiptDetail(receipt.id));
            resultsContainer.addView(entry);
            animateListItem(entry, resultIndex++);
        }
    }

    private List<Receipt> searchReceipts(String query) {
        List<Receipt> matches = new ArrayList<>();
        String normalizedQuery = normalizeSearch(query);
        for (Receipt receipt : receiptStore.getReceipts()) {
            if (receiptMatchesSearch(receipt, normalizedQuery)) {
                matches.add(receipt);
            }
        }
        return matches;
    }

    private boolean receiptMatchesSearch(Receipt receipt, String normalizedQuery) {
        if (matchesSearch(receipt.merchant, normalizedQuery)
                || matchesSearch(receipt.date, normalizedQuery)
                || (receipt.total != null && matchesSearch(totalSearchText(receipt), normalizedQuery))) {
            return true;
        }

        Category category = receiptStore.getCategory(receipt.categoryId);
        if (category != null && matchesSearch(category.name, normalizedQuery)) {
            return true;
        }

        for (ReceiptItem item : receipt.items) {
            if (matchesSearch(item.name, normalizedQuery)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesSearch(String value, String normalizedQuery) {
        return normalizeSearch(value).contains(normalizedQuery);
    }

    private String totalSearchText(Receipt receipt) {
        String plain = String.format(Locale.US, "%.2f", receipt.total);
        String currency = currencyFor(receipt);
        return plain + " " + plain.replace('.', ',') + " " + currency + " " + money(receipt.total, currency);
    }

    private void showFilterDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText month = input("Month YYYY-MM");
        EditText year = input("Year YYYY");
        EditText start = input("Start YYYY-MM-DD");
        EditText end = input("End YYYY-MM-DD");
        form.addView(month);
        form.addView(year);
        form.addView(start);
        form.addView(end);

        new AlertDialog.Builder(this)
                .setTitle("Filter totals")
                .setView(form)
                .setNegativeButton("All time", (dialog, which) -> {
                    activeFilter = DateFilter.all();
                    showCategories();
                })
                .setPositiveButton("Apply", (dialog, which) -> {
                    if (!month.getText().toString().trim().isEmpty()) {
                        activeFilter = DateFilter.month(month.getText().toString().trim());
                    } else if (!year.getText().toString().trim().isEmpty()) {
                        activeFilter = DateFilter.year(year.getText().toString().trim());
                    } else {
                        activeFilter = DateFilter.custom(start.getText().toString().trim(), end.getText().toString().trim());
                    }
                    showCategories();
                })
                .show();
    }

    private void showCreateCategoryDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText input = input("Category name");
        Button icon = secondaryButton("🧾");
        final String[] selectedIcon = {"🧾"};
        form.addView(input);
        form.addView(icon);
        icon.setOnClickListener(view -> showIconPicker(selectedIcon[0], pickedIcon -> {
            selectedIcon[0] = pickedIcon;
            icon.setText(pickedIcon);
        }));
        new AlertDialog.Builder(this)
                .setTitle("New category")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> {
                    if (!input.getText().toString().trim().isEmpty()) {
                        receiptStore.addCategory(input.getText().toString().trim(), selectedIcon[0]);
                        showCategories();
                    }
                })
                .show();
    }

    private void showEditCategoryDialog(String categoryId) {
        Category category = receiptStore.getCategory(categoryId);
        if (category == null) {
            return;
        }

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText input = input("Category name");
        input.setText(category.name);
        Button icon = secondaryButton(category.icon);
        final String[] selectedIcon = {category.icon};
        form.addView(input);
        form.addView(icon);
        icon.setOnClickListener(view -> showIconPicker(selectedIcon[0], pickedIcon -> {
            selectedIcon[0] = pickedIcon;
            icon.setText(pickedIcon);
        }));

        new AlertDialog.Builder(this)
                .setTitle("Edit category")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    receiptStore.updateCategory(categoryId, input.getText().toString(), selectedIcon[0]);
                    showCategory(categoryId);
                })
                .show();
    }

    private void showIconPicker(String currentIcon, IconCallback callback) {
        int checked = 0;
        for (int index = 0; index < CATEGORY_ICONS.length; index++) {
            if (CATEGORY_ICONS[index].equals(currentIcon)) {
                checked = index;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Choose icon")
                .setSingleChoiceItems(CATEGORY_ICONS, checked, (dialog, which) -> {
                    callback.onIconPicked(CATEGORY_ICONS[which]);
                    dialog.dismiss();
                })
                .show();
    }

    private void showMoveReceiptDialog(String receiptId) {
        Receipt receipt = receiptStore.getReceipt(receiptId);
        if (receipt == null) {
            return;
        }
        String originalCategoryId = receipt.categoryId;
        List<Category> categories = receiptStore.getCategories();
        String[] names = new String[categories.size()];
        for (int index = 0; index < categories.size(); index++) {
            names[index] = categories.get(index).icon + " " + categories.get(index).name;
        }
        new AlertDialog.Builder(this)
                .setTitle("Move receipt")
                .setItems(names, (dialog, which) -> {
                    String newCategoryId = categories.get(which).id;
                    receiptStore.moveReceipt(receiptId, newCategoryId);
                    settingsStore.rememberCategory(receipt.scanDetails.merchantId, receipt.merchant, newCategoryId);
                    if (!originalCategoryId.equals(newCategoryId)
                            && receiptStore.deleteEmptyAiSuggestedCategory(originalCategoryId)) {
                        toast("Removed empty suggested category.");
                    }
                    showReceiptDetail(receiptId);
                })
                .show();
    }

    private void showFullscreenPhoto(String receiptId) {
        Receipt receipt = receiptStore.getReceipt(receiptId);
        if (receipt == null) {
            return;
        }

        currentBackAction = () -> showReceiptDetail(receiptId);
        FrameLayout photoRoot = new FrameLayout(this);
        photoRoot.setBackgroundColor(Color.BLACK);
        transitionRootView(photoRoot, Color.BLACK);

        ImageView photo = new ImageView(this);
        loadPhoto(photo, new File(receipt.photoPath), 420, 760, ImageView.ScaleType.MATRIX);
        photoRoot.addView(photo, matchParent());
        installZoomablePhoto(photo);

        ImageButton close = floatingIconButton(R.drawable.ic_close);
        FrameLayout.LayoutParams closeParams = cornerButtonParams(Gravity.TOP | Gravity.END);
        photoRoot.addView(close, closeParams);
        close.setOnClickListener(view -> showReceiptDetail(receiptId));
    }

    private void showEvidencePhoto(Receipt receipt, ScanEvidence source) {
        float[] points = source.polygon();
        if (points == null || !hasPhoto(receipt)) return;
        ImageView image = new ImageView(this);
        image.setForeground(new Drawable() {
            private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path highlight = new Path();
            private final float[] mapped = new float[points.length];

            @Override
            public void draw(@NonNull Canvas canvas) {
                Drawable drawable = image.getDrawable();
                if (drawable == null) return;
                for (int i = 0; i < mapped.length; i += 2) {
                    mapped[i] = points[i] * drawable.getIntrinsicWidth();
                    mapped[i + 1] = points[i + 1] * drawable.getIntrinsicHeight();
                }
                image.getImageMatrix().mapPoints(mapped);
                highlight.reset();
                highlight.moveTo(mapped[0], mapped[1]);
                for (int i = 2; i < mapped.length; i += 2) highlight.lineTo(mapped[i], mapped[i + 1]);
                highlight.close();
                outline.setStyle(Paint.Style.FILL);
                outline.setColor(0x33FFD740);
                canvas.drawPath(highlight, outline);
                outline.setStyle(Paint.Style.STROKE);
                outline.setColor(0xFFFFD740);
                outline.setStrokeWidth(dp(2));
                canvas.drawPath(highlight, outline);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter filter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        image.setContentDescription("Highlighted area on the receipt photo");
        panel.addView(image, new LinearLayout.LayoutParams(match(), dp(360)));
        if (!source.text.isEmpty()) panel.addView(subtitle(source.text), matchWrap());
        new AlertDialog.Builder(this).setTitle("Receipt detail").setView(panel)
                .setPositiveButton("Close", null).show();
        loadPhoto(image, new File(receipt.photoPath), 420, 520, ImageView.ScaleType.MATRIX);
        installZoomablePhoto(image);
    }

    private void loadPhoto(ImageView imageView, File photoFile, int fallbackWidthDp, int fallbackHeightDp, ImageView.ScaleType scaleType) {
        imageView.setScaleType(scaleType);
        imageView.setBackgroundColor(palette.dark ? 0xFF0B0F0C : palette.iconWell);
        imageView.clearColorFilter();
        imageView.setImageDrawable(null);
        if (photoFile == null || !photoFile.exists() || !photoFile.isFile()) {
            return;
        }

        String photoId = photoFile.getAbsolutePath() + ":" + photoFile.lastModified();
        imageView.setTag(photoId);
        imageView.post(() -> {
            int targetWidth = imageView.getWidth() > 0 ? imageView.getWidth() : dp(fallbackWidthDp);
            int targetHeight = imageView.getHeight() > 0 ? imageView.getHeight() : dp(fallbackHeightDp);
            String cacheKey = photoId + ":" + Math.max(1, targetWidth) + "x" + Math.max(1, targetHeight);
            imageView.setTag(cacheKey);

            Bitmap cached = imageCache.get(cacheKey);
            if (cached != null) {
                setPhotoBitmap(imageView, cached, false);
                return;
            }

            imageExecutor.execute(() -> {
                Bitmap decoded = decodeSampledPhoto(photoFile, targetWidth, targetHeight);
                if (decoded != null) {
                    imageCache.put(cacheKey, decoded);
                }
                runOnUiThread(() -> {
                    if (!cacheKey.equals(imageView.getTag()) || decoded == null) {
                        return;
                    }
                    setPhotoBitmap(imageView, decoded, true);
                });
            });
        });
    }

    private void setPhotoBitmap(ImageView imageView, Bitmap bitmap, boolean fadeIn) {
        imageView.clearColorFilter();
        if (fadeIn) {
            imageView.setAlpha(0f);
        }
        imageView.setImageBitmap(bitmap);
        if (imageView.getScaleType() == ImageView.ScaleType.MATRIX) {
            imageView.post(() -> fitPhotoToView(imageView));
        }
        imageView.animate().cancel();
        imageView.animate()
                .alpha(1f)
                .setDuration(fadeIn ? 150 : 0)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void installZoomablePhoto(ImageView photo) {
        final float minScale = 1f;
        final float maxScale = 4f;
        final float[] userScale = {minScale};
        final float[] lastX = {0f};
        final float[] lastY = {0f};
        final boolean[] moved = {false};

        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float targetScale = Math.max(minScale, Math.min(maxScale, userScale[0] * detector.getScaleFactor()));
                float factor = targetScale / userScale[0];
                if (Math.abs(factor - 1f) < 0.001f) {
                    return true;
                }

                Matrix matrix = new Matrix(photo.getImageMatrix());
                matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                userScale[0] = targetScale;
                applyBoundedPhotoMatrix(photo, matrix);
                return true;
            }
        });

        GestureDetector gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent event) {
                if (userScale[0] > 1.05f) {
                    userScale[0] = minScale;
                    fitPhotoToView(photo);
                    return true;
                }

                float targetScale = 2.25f;
                Matrix matrix = new Matrix(photo.getImageMatrix());
                matrix.postScale(targetScale, targetScale, event.getX(), event.getY());
                userScale[0] = targetScale;
                applyBoundedPhotoMatrix(photo, matrix);
                return true;
            }
        });

        photo.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (userScale[0] == minScale && photo.getDrawable() != null) {
                fitPhotoToView(photo);
            }
        });

        photo.setOnTouchListener((view, event) -> {
            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            if (event.getPointerCount() > 1) {
                moved[0] = true;
                return true;
            }

            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                lastX[0] = event.getX();
                lastY[0] = event.getY();
                moved[0] = false;
                return true;
            }

            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && userScale[0] > minScale) {
                float dx = event.getX() - lastX[0];
                float dy = event.getY() - lastY[0];
                if (Math.abs(dx) > 1f || Math.abs(dy) > 1f) {
                    Matrix matrix = new Matrix(photo.getImageMatrix());
                    matrix.postTranslate(dx, dy);
                    applyBoundedPhotoMatrix(photo, matrix);
                    moved[0] = true;
                }
                lastX[0] = event.getX();
                lastY[0] = event.getY();
                return true;
            }

            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                if (userScale[0] <= minScale && moved[0]) {
                    fitPhotoToView(photo);
                }
                return true;
            }

            return userScale[0] > minScale || scaleDetector.isInProgress();
        });
    }

    private void fitPhotoToView(ImageView imageView) {
        Drawable drawable = imageView.getDrawable();
        if (drawable == null || imageView.getWidth() <= 0 || imageView.getHeight() <= 0) {
            return;
        }

        int drawableWidth = drawable.getIntrinsicWidth();
        int drawableHeight = drawable.getIntrinsicHeight();
        if (drawableWidth <= 0 || drawableHeight <= 0) {
            return;
        }

        RectF drawableBounds = new RectF(0, 0, drawableWidth, drawableHeight);
        RectF viewBounds = new RectF(0, 0, imageView.getWidth(), imageView.getHeight());
        Matrix matrix = new Matrix();
        matrix.setRectToRect(drawableBounds, viewBounds, Matrix.ScaleToFit.CENTER);
        imageView.setImageMatrix(matrix);
    }

    private void applyBoundedPhotoMatrix(ImageView imageView, Matrix matrix) {
        RectF bounds = photoBounds(imageView, matrix);
        if (bounds == null) {
            return;
        }

        float dx = 0f;
        float dy = 0f;
        float viewWidth = imageView.getWidth();
        float viewHeight = imageView.getHeight();

        if (bounds.width() <= viewWidth) {
            dx = (viewWidth - bounds.width()) / 2f - bounds.left;
        } else if (bounds.left > 0) {
            dx = -bounds.left;
        } else if (bounds.right < viewWidth) {
            dx = viewWidth - bounds.right;
        }

        if (bounds.height() <= viewHeight) {
            dy = (viewHeight - bounds.height()) / 2f - bounds.top;
        } else if (bounds.top > 0) {
            dy = -bounds.top;
        } else if (bounds.bottom < viewHeight) {
            dy = viewHeight - bounds.bottom;
        }

        matrix.postTranslate(dx, dy);
        imageView.setImageMatrix(matrix);
    }

    private RectF photoBounds(ImageView imageView, Matrix matrix) {
        Drawable drawable = imageView.getDrawable();
        if (drawable == null) {
            return null;
        }

        int drawableWidth = drawable.getIntrinsicWidth();
        int drawableHeight = drawable.getIntrinsicHeight();
        if (drawableWidth <= 0 || drawableHeight <= 0) {
            return null;
        }

        RectF bounds = new RectF(0, 0, drawableWidth, drawableHeight);
        matrix.mapRect(bounds);
        return bounds;
    }

    private Bitmap decodeSampledPhoto(File photoFile, int targetWidth, int targetHeight) {
        int safeWidth = Math.max(dp(64), targetWidth);
        int safeHeight = Math.max(dp(64), targetHeight);

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photoFile.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, safeWidth, safeHeight);
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inDither = true;
        Bitmap bitmap = BitmapFactory.decodeFile(photoFile.getAbsolutePath(), options);
        return bitmap == null ? null : rotatePhotoIfNeeded(photoFile, bitmap);
    }

    private int sampleSize(int sourceWidth, int sourceHeight, int targetWidth, int targetHeight) {
        int sampleSize = 1;
        int halfWidth = sourceWidth / 2;
        int halfHeight = sourceHeight / 2;
        while ((halfWidth / sampleSize) >= targetWidth && (halfHeight / sampleSize) >= targetHeight) {
            sampleSize *= 2;
        }
        return Math.max(1, sampleSize);
    }

    private Bitmap rotatePhotoIfNeeded(File photoFile, Bitmap bitmap) {
        try {
            ExifInterface exif = new ExifInterface(photoFile.getAbsolutePath());
            int degrees = exif.getRotationDegrees();
            if (degrees == 0 && !exif.isFlipped()) {
                return bitmap;
            }

            Matrix matrix = new Matrix();
            if (exif.isFlipped()) matrix.setScale(-1, 1);
            matrix.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) {
                bitmap.recycle();
            }
            return rotated;
        } catch (Exception ignored) {
            return bitmap;
        }
    }

    private void showLoading(String message) {
        currentBackAction = null;
        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER);
        loading.setBackgroundColor(palette.surface);
        ProgressBar progress = new ProgressBar(this);
        TextView text = subtitle(message);
        text.setGravity(Gravity.CENTER);
        loading.addView(progress);
        loading.addView(text);
        transitionRootView(loading, palette.surface);
    }

    private ScrollView page(String titleText, Runnable backAction) {
        currentBackAction = backAction;
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(palette.surface);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(18), dp(18), dp(34));
        scrollView.addView(content, matchWrap());
        content.addView(topBar(titleText, backAction), matchWrap());
        transitionRootView(scrollView, palette.surface);
        return scrollView;
    }

    private LinearLayout topBar(String titleText, Runnable backAction) {
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(4), 0, dp(16));
        if (backAction != null) {
            ImageButton back = topBarIconButton(R.drawable.ic_back);
            bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));
            back.setOnClickListener(view -> backAction.run());
        }
        TextView title = title(titleText);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, wrap(), 1);
        if (backAction != null) {
            titleParams.leftMargin = dp(8);
        }
        bar.addView(title, titleParams);
        return bar;
    }

    private LinearLayout cameraHeader() {
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER);
        header.setPadding(dp(14), 0, dp(16), 0);
        header.setBackground(rounded(0xAA000000, dp(999)));

        ImageView receipt = new ImageView(this);
        receipt.setImageResource(R.drawable.ic_receipt);
        receipt.setColorFilter(Color.WHITE);
        header.addView(receipt, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView title = new TextView(this);
        title.setText("Receiptory");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(wrap(), wrap());
        titleParams.leftMargin = dp(8);
        header.addView(title, titleParams);
        return header;
    }

    private LinearLayout categoryCard(Category category) {
        LinearLayout card = row();
        card.setBackground(withRipple(roundedStroke(palette.panel, dp(18), palette.stroke, 1)));
        installPressFeedback(card);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(14);
        card.setLayoutParams(params);

        TextView icon = new TextView(this);
        icon.setText(category.icon);
        icon.setTextSize(24);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(rounded(palette.iconWell, dp(14)));
        card.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, wrap(), 1);
        copyParams.leftMargin = dp(14);
        TextView name = title(category.name);
        name.setTextSize(19);
        TextView total = subtitle(formatTotals(spendingByCurrency(receiptStore.getReceiptsForCategory(category.id), activeFilter)));
        total.setText("Total spent: " + total.getText());
        copy.addView(name);
        copy.addView(total);
        card.addView(copy, copyParams);

        ImageView receiptIcon = new ImageView(this);
        receiptIcon.setImageResource(R.drawable.ic_receipt);
        receiptIcon.setColorFilter(palette.muted);
        card.addView(receiptIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));
        return card;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(roundedStroke(palette.panel, dp(18), palette.stroke, 1));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(12);
        card.setLayoutParams(params);
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        return row;
    }

    private TextView title(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(palette.text);
        view.setTextSize(22);
        view.setGravity(Gravity.START);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setIncludeFontPadding(false);
        return view;
    }

    private TextView subtitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(palette.muted);
        view.setTextSize(16);
        view.setPadding(0, dp(6), 0, dp(6));
        view.setLineSpacing(dp(2), 1.0f);
        return view;
    }

    private TextView label(String text) {
        TextView view = subtitle(text);
        view.setTextColor(palette.text);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, dp(10), 0, dp(8));
        return view;
    }

    private TextView chip(String text) {
        TextView chip = subtitle(text);
        chip.setTextColor(palette.accent);
        chip.setTextSize(14);
        chip.setBackground(rounded(palette.chip, dp(999)));
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        chip.setLayoutParams(params);
        return chip;
    }

    private EditText input(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.muted);
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setPadding(dp(14), 0, dp(14), 0);
        input.setBackground(roundedStroke(palette.input, dp(14), palette.stroke, 1));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(8);
        params.bottomMargin = dp(8);
        input.setLayoutParams(params);
        return input;
    }

    private Button primaryButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(palette.buttonText);
        button.setTextSize(16);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setAllCaps(false);
        button.setBackground(withRipple(rounded(palette.accent, dp(16))));
        installPressFeedback(button);
        button.setMinHeight(dp(52));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(16);
        button.setLayoutParams(params);
        return button;
    }

    private Button secondaryButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(palette.text);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setBackground(withRipple(roundedStroke(palette.panel, dp(16), palette.stroke, 1)));
        installPressFeedback(button);
        button.setMinHeight(dp(52));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(10);
        button.setLayoutParams(params);
        return button;
    }

    private Button iconButtonText(int iconRes, String text) {
        Button button = secondaryButton(text);
        button.setPadding(dp(18), 0, dp(18), 0);
        Drawable icon = ContextCompat.getDrawable(this, iconRes);
        if (icon != null) {
            icon.setTint(palette.accent);
            button.setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null);
            button.setCompoundDrawablePadding(dp(12));
        }
        return button;
    }

    private ImageButton floatingIconButton(int iconRes) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(Color.WHITE);
        button.setPadding(dp(15), dp(15), dp(15), dp(15));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(withRipple(rounded(0x99000000, dp(18))));
        installPressFeedback(button);
        return button;
    }

    private ImageButton toolbarIconButton(int iconRes) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(palette.accent);
        button.setPadding(dp(14), dp(14), dp(14), dp(14));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(withRipple(roundedStroke(palette.panel, dp(16), palette.stroke, 1)));
        installPressFeedback(button);
        return button;
    }

    private ImageButton topBarIconButton(int iconRes) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(palette.text);
        button.setPadding(dp(14), dp(14), dp(14), dp(14));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(withRipple(rounded(palette.chip, dp(16))));
        installPressFeedback(button);
        return button;
    }

    private void addThemeOption(RadioGroup group, String theme, String label) {
        android.widget.RadioButton option = new android.widget.RadioButton(this);
        option.setText(label);
        option.setTag(theme);
        option.setTextColor(palette.text);
        option.setId(View.generateViewId());
        group.addView(option);
        if (settingsStore.getTheme().equals(theme)) {
            option.setChecked(true);
        }
    }

    private String currencyFor(Receipt receipt) {
        return ReceiptCurrency.effective(receipt.scanDetails.currencyCode, settingsStore.getCurrencyCode());
    }

    private Map<String, Double> spendingByCurrency(List<Receipt> receipts, DateFilter filter) {
        Map<String, Double> result = new java.util.TreeMap<>();
        for (Receipt receipt : receipts) {
            if (hasSummaryAmount(receipt) && filter.matches(receipt.date)) {
                result.merge(currencyFor(receipt), receipt.totalForSummaries(), Double::sum);
            }
        }
        return result;
    }

    private String formatTotals(Map<String, Double> amounts) {
        if (amounts.isEmpty()) return money(0.0, settingsStore.getCurrencyCode());
        List<String> formatted = new ArrayList<>();
        for (Map.Entry<String, Double> amount : amounts.entrySet()) {
            formatted.add(money(amount.getValue(), amount.getKey()));
        }
        return android.text.TextUtils.join(" · ", formatted);
    }

    private static boolean hasSummaryAmount(Receipt receipt) {
        return receipt.total != null && !receipt.scanDetails.issues.containsKey(CURRENCY);
    }

    private String receiptMoney(Receipt receipt, Double amount) {
        if (amount != null && receipt.scanDetails.issues.containsKey(CURRENCY)) {
            return String.format(Locale.getDefault(), "%.2f", amount);
        }
        return money(amount, currencyFor(receipt));
    }

    private String money(Double amount, String code) {
        if (amount == null) {
            return "Total missing";
        }
        NumberFormat format = NumberFormat.getCurrencyInstance(Locale.getDefault());
        try {
            Currency currency = Currency.getInstance(code);
            format.setCurrency(currency);
            if (currency.getDefaultFractionDigits() >= 0) {
                format.setMinimumFractionDigits(currency.getDefaultFractionDigits());
                format.setMaximumFractionDigits(currency.getDefaultFractionDigits());
            }
        } catch (IllegalArgumentException ignored) {
        }
        return format.format(amount);
    }

    private String formatDecimal(double amount) {
        if (amount == (long) amount) {
            return String.valueOf((long) amount);
        }
        return String.valueOf(amount);
    }

    private double parseAmount(String value) {
        String normalized = value == null ? "" : value.trim().replace(',', '.');
        BigDecimal amount = new BigDecimal(normalized);
        if (amount.abs().compareTo(BigDecimal.valueOf(999_999_999_999L)) > 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new NumberFormatException("Use an amount with at most two decimal places");
        }
        return amount.doubleValue();
    }

    private static String normalizeSearch(String value) {
        String normalized = Normalizer.normalize(value == null ? "" : value.trim(), Normalizer.Form.NFD);
        return normalized.replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private void attachSwipe(View view, Runnable swipeLeftAction, Runnable swipeRightAction) {
        final float[] downX = {0};
        final float[] downY = {0};
        view.setOnTouchListener((touchedView, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                downX[0] = event.getX();
                downY[0] = event.getY();
                return false;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float deltaX = event.getX() - downX[0];
                float deltaY = event.getY() - downY[0];
                if (Math.abs(deltaX) > dp(90) && Math.abs(deltaX) > Math.abs(deltaY) * 1.4f) {
                    if (deltaX < 0 && swipeLeftAction != null) {
                        swipeLeftAction.run();
                        return true;
                    }
                    if (deltaX > 0 && swipeRightAction != null) {
                        swipeRightAction.run();
                        return true;
                    }
                }
            }
            return false;
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message == null ? "Something went wrong." : message, Toast.LENGTH_LONG).show();
    }

    private void openExternalUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception exception) {
            toast("Could not open link: " + exception.getMessage());
        }
    }

    private void applySystemBars() {
        getWindow().setStatusBarColor(palette.surface);
        getWindow().setNavigationBarColor(palette.surface);
        int flags = 0;
        if (!palette.dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    private Drawable withRipple(Drawable content) {
        int rippleColor = Color.argb(
                palette.dark ? 80 : 54,
                Color.red(palette.accent),
                Color.green(palette.accent),
                Color.blue(palette.accent)
        );
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    private void installPressFeedback(View view) {
        view.setClickable(true);
        view.setOnTouchListener((pressedView, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && pressedView.isEnabled()) {
                pressedView.animate().cancel();
                pressedView.animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .setDuration(55)
                        .start();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                pressedView.animate().cancel();
                pressedView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(115)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
            return false;
        });
    }

    private void transitionRootView(View view, int backgroundColor) {
        cancelAiCall();
        pageBackCallback.setEnabled(currentBackAction != null);
        root.setBackgroundColor(backgroundColor);
        List<View> oldViews = new ArrayList<>();
        for (int index = 0; index < root.getChildCount(); index++) {
            oldViews.add(root.getChildAt(index));
        }

        view.setAlpha(0f);
        view.setTranslationY(dp(6));
        root.addView(view, matchParent());

        for (View oldView : oldViews) {
            oldView.animate().cancel();
            oldView.setClickable(false);
            oldView.animate()
                    .alpha(0f)
                    .setDuration(120)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> root.removeView(oldView))
                    .start();
        }

        view.animate().cancel();
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(oldViews.isEmpty() ? 120 : 170)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void animateListItem(View view, int index) {
        view.setAlpha(0f);
        view.setTranslationY(dp(8));
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(Math.min(index * 18L, 126L))
                .setDuration(150)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable roundedStroke(int color, int radius, int strokeColor, int strokeDp) {
        GradientDrawable drawable = rounded(color, radius);
        drawable.setStroke(dp(strokeDp), strokeColor);
        return drawable;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            showCamera();
        } else {
            toast("Camera permission is needed to photograph receipts.");
        }
    }

    private void requestCameraPermissionWithContext() {
        new AlertDialog.Builder(this)
                .setTitle("Camera access")
                .setMessage("Receiptory uses the camera to photograph receipts. Photos are scanned and stored on this device.")
                .setNegativeButton("Not now", (dialog, which) ->
                        toast("Camera permission is needed to photograph receipts."))
                .setPositiveButton("Continue", (dialog, which) ->
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST))
                .show();
    }

    private FrameLayout.LayoutParams cornerButtonParams(int gravity) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(58), dp(58), gravity);
        params.topMargin = dp(28);
        params.leftMargin = dp(18);
        params.rightMargin = dp(18);
        return params;
    }

    private LinearLayout.LayoutParams weightedButton() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(54), 1);
        params.leftMargin = dp(6);
        params.rightMargin = dp(6);
        return params;
    }

    private LinearLayout.LayoutParams compactButtonParams() {
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(12);
        params.bottomMargin = dp(4);
        return params;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(match(), wrap());
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(match(), match());
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private int match() {
        return ViewGroup.LayoutParams.MATCH_PARENT;
    }

    private int wrap() {
        return ViewGroup.LayoutParams.WRAP_CONTENT;
    }

    private static class Palette {
        final int surface;
        final int panel;
        final int text;
        final int muted;
        final int accent;
        final int buttonText;
        final int chip;
        final int iconWell;
        final int input;
        final int stroke;
        final int shutter;
        final int shutterRing;
        final boolean dark;

        Palette(
                int surface,
                int panel,
                int text,
                int muted,
                int accent,
                int buttonText,
                int chip,
                int iconWell,
                int input,
                int stroke,
                int shutter,
                int shutterRing,
                boolean dark
        ) {
            this.surface = surface;
            this.panel = panel;
            this.text = text;
            this.muted = muted;
            this.accent = accent;
            this.buttonText = buttonText;
            this.chip = chip;
            this.iconWell = iconWell;
            this.input = input;
            this.stroke = stroke;
            this.shutter = shutter;
            this.shutterRing = shutterRing;
            this.dark = dark;
        }

        static Palette from(MainActivity activity, String mode) {
            boolean dark = SettingsStore.THEME_DARK.equals(mode);
            if (SettingsStore.THEME_SYSTEM.equals(mode)) {
                int uiMode = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
                dark = uiMode == Configuration.UI_MODE_NIGHT_YES;
            }
            if (dark) {
                return new Palette(
                        0xFF101411,
                        0xFF1B221D,
                        0xFFF6F2E9,
                        0xFFB7C2B9,
                        0xFF7AC7A4,
                        0xFF07120C,
                        0xFF24332B,
                        0xFF26392F,
                        0xFF141A16,
                        0xFF314038,
                        0xFFF8F3E8,
                        0xFF7AC7A4,
                        true
                );
            }
            return new Palette(
                    0xFFF4F0E7,
                    0xFFFFFCF6,
                    0xFF18231D,
                    0xFF647268,
                    0xFF24745A,
                    0xFFFFFFFF,
                    0xFFE4EFE8,
                    0xFFEAF1E9,
                    0xFFFFFFFF,
                    0xFFE1DACE,
                    0xFFFFFBF1,
                    0xFF24745A,
                    false
            );
        }
    }

    private interface IconCallback {
        void onIconPicked(String icon);
    }

    private static class EditItemRow {
        final ReceiptItem original;
        final EditText name;
        final EditText cost;
        final EditText quantity;
        final EditText quantityUnit;
        final EditText unitPrice;
        ReceiptItem.Kind kind;
        CheckBox confirmed;
        boolean deleted;

        EditItemRow(ReceiptItem original, EditText name, EditText cost, EditText quantity,
                    EditText quantityUnit, EditText unitPrice) {
            this.original = original;
            this.name = name;
            this.cost = cost;
            this.quantity = quantity;
            this.quantityUnit = quantityUnit;
            this.unitPrice = unitPrice;
            this.kind = original.kind;
        }
    }
}
