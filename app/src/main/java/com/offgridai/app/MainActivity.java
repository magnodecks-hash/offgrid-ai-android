package com.offgridai.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tlamatini v2.0 — Offline AI + Verified Scryfall MTG Companion + Deck Builder + Life Counter.
 * Runs on Android 4.0+ (minSdk 14, native engine API 16+) through Android 15+ (targetSdk 34).
 * Tuned specifically to stay crash-safe on 1 GB RAM devices.
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREFS = "tlamatini_prefs";
    private static final String KEY_LANG = "lang";
    private static final String KEY_SYS_PROMPT = "sys_prompt";
    private static final String KEY_MODEL_PATH = "model_path";
    private static final String KEY_MODEL_NAME = "model_name";
    private static final String KEY_MAX_TOKENS = "max_tokens";
    private static final String KEY_TEMP = "temperature";
    private static final String KEY_CTX = "ctx_size";
    private static final String KEY_TEXT_SIZE = "text_size_sp";
    private static final String KEY_ACTIVE_CHAT = "active_chat_id";
    private static final String KEY_ACTIVE_DECK = "active_deck_id";

    private static final String BUNDLED_MODEL_ASSET = "model.gguf";
    private static final int REQ_PICK_GGUF = 2001;
    private static final int REQ_PICK_BACKUP = 2002;

    private static final int TAB_CHATS = 0;
    private static final int TAB_MTG = 1;
    private static final int TAB_DECKS = 2;
    private static final int TAB_LIFE = 3;
    private static final int TAB_SETTINGS = 4;

    private final I18n i18n = new I18n();
    private final Random random = new Random();

    private SharedPreferences prefs;
    private LlamaEngine engine;
    private SecurityManager sec;
    private AppDatabase appDb;
    private MtgDatabase mtgDb;

    // Top-level containers
    private View layoutMainApp;
    private View layoutLockOverlay;
    private TextView tvLockSubtitle;
    private EditText etLockInput;
    private TextView tvLockError;
    private Button btnUnlock;
    private Button btnLockLang;

    // Header
    private TextView tvStatus;
    private Button btnLockHeader;
    private Button btnLangToggle;

    // Tabs
    private View tabChats, tabMtg, tabDecks, tabLife, tabSettings;
    private Button navChats, navMtg, navDecks, navLife, navSettings;
    private int currentTab = TAB_CHATS;

    // Chat views
    private Button btnChatList, btnNewChat, btnMemory;
    private ListView listView;
    private Button chipExplainCard, chipDeckIdeas, chipTranslate, chipFreeRam;
    private Button btnPasteChat, btnSend, btnStop;
    private EditText etPrompt;

    private final List<ChatMessage> messages = new ArrayList<>();
    private ChatAdapter chatAdapter;
    private long currentChatId = -1;

    // MTG views
    private EditText etMtgSearch;
    private Button btnPasteMtg, btnMtgSearch, btnMtgUpdateQuick;
    private Spinner spMtgFormat, spMtgColor;
    private TextView tvMtgStatus;
    private ListView lvMtgResults;
    private final List<MtgDatabase.Card> mtgResults = new ArrayList<>();
    private ArrayAdapter<String> mtgListAdapter;
    private final List<String> mtgDisplayList = new ArrayList<>();

    // Deck views
    private Button btnSelectDeck, btnNewDeck, btnDeckSuggest, btnDeckImport, btnDeckCopy, btnDeckDelete;
    private TextView tvDeckSummary;
    private ListView lvDeckCards;
    private long currentDeckId = -1;
    private final List<AppDatabase.DeckEntry> currentDeckCards = new ArrayList<>();
    private ArrayAdapter<String> deckListAdapter;
    private final List<String> deckDisplayList = new ArrayList<>();

    // Life counter views & state
    private Button btnLifePlayers, btnLifeStart, btnLifeReset, btnCoin, btnD6, btnD20;
    private TextView tvDiceResult;
    private LinearLayout containerPlayers;
    private int lifePlayerCount = 2;
    private int lifeStartAmount = 40;
    private final int[] playerLife = new int[]{40, 40, 40, 40};
    private final int[] playerCmdr = new int[]{0, 0, 0, 0};
    private final int[] playerPoison = new int[]{0, 0, 0, 0};

    // Settings views
    private TextView tvSecAiTitle, tvSettingsModelInfo, tvLblSysPrompt, tvLblMaxTok, tvLblTemp, tvLblCtx;
    private TextView tvTextSizeLabel, tvSecMtgTitle, tvSettingsMtgInfo, tvSecPinTitle, tvAutoLockLabel, tvSecBackupTitle;
    private Button btnToggleRam, btnImportGguf, btnSaveAiSettings, btnSettingsMtgUpdate;
    private Button btnSetPin, btnDisablePin, btnExportBackup, btnImportBackup, btnDeleteAllChats;
    private EditText etSettingsSysPrompt, etSettingsMaxTokens, etSettingsTemp, etSettingsCtx;
    private SeekBar sbTextSize;
    private Spinner spAutoLock;
    private boolean settingAutoLockSpinner = false;

    // Engine & runtime state
    private volatile boolean isGenerating = false;
    private volatile boolean isModelLoading = false;
    private volatile boolean isMtgUpdating = false;
    private boolean postUnlockInitialized = false;

    private String systemPrompt;
    private String activeModelPath = "";
    private String activeModelName = "SmolLM2-360M (bundled)";
    private int maxTokens = 220;
    private float temperature = 0.7f;
    private int ctxSize = 512; // Crash-safe default for 1 GB RAM
    private float textSizeSp = 14f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        i18n.setLang(prefs.getString(KEY_LANG, I18n.LANG_EN));
        systemPrompt = prefs.getString(KEY_SYS_PROMPT, "");
        activeModelPath = prefs.getString(KEY_MODEL_PATH, "");
        activeModelName = prefs.getString(KEY_MODEL_NAME, "SmolLM2-360M (bundled)");
        maxTokens = prefs.getInt(KEY_MAX_TOKENS, 220);
        temperature = prefs.getFloat(KEY_TEMP, 0.7f);
        ctxSize = prefs.getInt(KEY_CTX, 512);
        textSizeSp = prefs.getFloat(KEY_TEXT_SIZE, 14f);

        engine = new LlamaEngine();
        sec = new SecurityManager(this, engine);
        mtgDb = new MtgDatabase(this);

        bindViews();
        wireEvents();
        applyLanguage();
        showLockIfNeeded();
    }

    @Override
    protected void onStop() {
        super.onStop();
        sec.onAppBackgrounded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showLockIfNeeded();
    }

    private void bindViews() {
        layoutMainApp = findViewById(R.id.layoutMainApp);
        layoutLockOverlay = findViewById(R.id.layoutLockOverlay);
        tvLockSubtitle = findViewById(R.id.tvLockSubtitle);
        etLockInput = findViewById(R.id.etLockInput);
        tvLockError = findViewById(R.id.tvLockError);
        btnUnlock = findViewById(R.id.btnUnlock);
        btnLockLang = findViewById(R.id.btnLockLang);

        tvStatus = findViewById(R.id.tvStatus);
        btnLockHeader = findViewById(R.id.btnLockHeader);
        btnLangToggle = findViewById(R.id.btnLangToggle);

        tabChats = findViewById(R.id.tabChats);
        tabMtg = findViewById(R.id.tabMtg);
        tabDecks = findViewById(R.id.tabDecks);
        tabLife = findViewById(R.id.tabLife);
        tabSettings = findViewById(R.id.tabSettings);

        navChats = findViewById(R.id.navChats);
        navMtg = findViewById(R.id.navMtg);
        navDecks = findViewById(R.id.navDecks);
        navLife = findViewById(R.id.navLife);
        navSettings = findViewById(R.id.navSettings);

        btnChatList = findViewById(R.id.btnChatList);
        btnNewChat = findViewById(R.id.btnNewChat);
        btnMemory = findViewById(R.id.btnMemory);
        listView = findViewById(R.id.listView);
        chipExplainCard = findViewById(R.id.chipExplainCard);
        chipDeckIdeas = findViewById(R.id.chipDeckIdeas);
        chipTranslate = findViewById(R.id.chipTranslate);
        chipFreeRam = findViewById(R.id.chipFreeRam);
        btnPasteChat = findViewById(R.id.btnPasteChat);
        etPrompt = findViewById(R.id.etPrompt);
        btnSend = findViewById(R.id.btnSend);
        btnStop = findViewById(R.id.btnStop);

        etMtgSearch = findViewById(R.id.etMtgSearch);
        btnPasteMtg = findViewById(R.id.btnPasteMtg);
        btnMtgSearch = findViewById(R.id.btnMtgSearch);
        btnMtgUpdateQuick = findViewById(R.id.btnMtgUpdateQuick);
        spMtgFormat = findViewById(R.id.spMtgFormat);
        spMtgColor = findViewById(R.id.spMtgColor);
        tvMtgStatus = findViewById(R.id.tvMtgStatus);
        lvMtgResults = findViewById(R.id.lvMtgResults);

        btnSelectDeck = findViewById(R.id.btnSelectDeck);
        btnNewDeck = findViewById(R.id.btnNewDeck);
        btnDeckSuggest = findViewById(R.id.btnDeckSuggest);
        btnDeckImport = findViewById(R.id.btnDeckImport);
        btnDeckCopy = findViewById(R.id.btnDeckCopy);
        btnDeckDelete = findViewById(R.id.btnDeckDelete);
        tvDeckSummary = findViewById(R.id.tvDeckSummary);
        lvDeckCards = findViewById(R.id.lvDeckCards);

        btnLifePlayers = findViewById(R.id.btnLifePlayers);
        btnLifeStart = findViewById(R.id.btnLifeStart);
        btnLifeReset = findViewById(R.id.btnLifeReset);
        btnCoin = findViewById(R.id.btnCoin);
        btnD6 = findViewById(R.id.btnD6);
        btnD20 = findViewById(R.id.btnD20);
        tvDiceResult = findViewById(R.id.tvDiceResult);
        containerPlayers = findViewById(R.id.containerPlayers);

        tvSecAiTitle = findViewById(R.id.tvSecAiTitle);
        tvSettingsModelInfo = findViewById(R.id.tvSettingsModelInfo);
        tvLblSysPrompt = findViewById(R.id.tvLblSysPrompt);
        tvLblMaxTok = findViewById(R.id.tvLblMaxTok);
        tvLblTemp = findViewById(R.id.tvLblTemp);
        tvLblCtx = findViewById(R.id.tvLblCtx);
        tvTextSizeLabel = findViewById(R.id.tvTextSizeLabel);
        tvSecMtgTitle = findViewById(R.id.tvSecMtgTitle);
        tvSettingsMtgInfo = findViewById(R.id.tvSettingsMtgInfo);
        tvSecPinTitle = findViewById(R.id.tvSecPinTitle);
        tvAutoLockLabel = findViewById(R.id.tvAutoLockLabel);
        tvSecBackupTitle = findViewById(R.id.tvSecBackupTitle);

        btnToggleRam = findViewById(R.id.btnToggleRam);
        btnImportGguf = findViewById(R.id.btnImportGguf);
        btnSaveAiSettings = findViewById(R.id.btnSaveAiSettings);
        btnSettingsMtgUpdate = findViewById(R.id.btnSettingsMtgUpdate);
        btnSetPin = findViewById(R.id.btnSetPin);
        btnDisablePin = findViewById(R.id.btnDisablePin);
        btnExportBackup = findViewById(R.id.btnExportBackup);
        btnImportBackup = findViewById(R.id.btnImportBackup);
        btnDeleteAllChats = findViewById(R.id.btnDeleteAllChats);

        etSettingsSysPrompt = findViewById(R.id.etSettingsSysPrompt);
        etSettingsMaxTokens = findViewById(R.id.etSettingsMaxTokens);
        etSettingsTemp = findViewById(R.id.etSettingsTemp);
        etSettingsCtx = findViewById(R.id.etSettingsCtx);
        sbTextSize = findViewById(R.id.sbTextSize);
        spAutoLock = findViewById(R.id.spAutoLock);

        chatAdapter = new ChatAdapter(this, messages, new ChatAdapter.OnCopyClickListener() {
            @Override
            public void onCopy(String text) {
                copyToClipboard(text);
                toast(i18n.t("Copied!", "¡Copiado!"));
            }
        });
        chatAdapter.setTextSizeSp(textSizeSp);
        listView.setAdapter(chatAdapter);

        mtgListAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, mtgDisplayList);
        lvMtgResults.setAdapter(mtgListAdapter);

        deckListAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, deckDisplayList);
        lvDeckCards.setAdapter(deckListAdapter);

        String[] formats = new String[]{"All", "commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"};
        spMtgFormat.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, formats));
        String[] colors = new String[]{"ALL", "W", "U", "B", "R", "G", "C", "WU", "UB", "BR", "RG", "GW", "WB", "UR", "BG", "RW", "GU"};
        spMtgColor.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, colors));
    }

    private void wireEvents() {
        // Lock overlay
        btnUnlock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleUnlockAttempt();
            }
        });
        btnLockLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLanguage();
            }
        });

        // Header
        btnLangToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLanguage();
            }
        });
        btnLockHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sec.isPinEnabled()) {
                    toast(i18n.t("Set a daily PIN in Settings first.", "Configura un PIN diario en Ajustes primero."));
                    selectTab(TAB_SETTINGS);
                } else {
                    sec.lockNow();
                    showLockIfNeeded();
                }
            }
        });

        // Bottom navigation
        navChats.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_CHATS); } });
        navMtg.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_MTG); } });
        navDecks.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_DECKS); } });
        navLife.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_LIFE); } });
        navSettings.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_SETTINGS); } });

        // Chat tab controls
        btnChatList.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showChatsManagerDialog(); } });
        btnNewChat.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { startNewChat(); } });
        btnMemory.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMemoryDialog(); } });
        btnPasteChat.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pasteInto(etPrompt); } });
        btnSend.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sendMessage(); } });
        btnStop.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (isGenerating) engine.nativeStop(); } });

        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                copyToClipboard(messages.get(position).text);
                toast(i18n.t("Copied!", "¡Copiado!"));
                return true;
            }
        });

        // Extra #5: Quick Action Chips
        chipExplainCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etPrompt.setText(i18n.t("Explain MTG card \"Rhystic Study\" and its rulings", "Explica la carta MTG \"Rhystic Study\" y sus reglas"));
                etPrompt.setSelection(etPrompt.getText().length());
            }
        });
        chipDeckIdeas.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(TAB_DECKS);
                showDeckSuggestDialog();
            }
        });
        chipTranslate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String prefix = i18n.isEs() ? "Traduce al inglés americano: " : "Translate to American Spanish: ";
                etPrompt.setText(prefix + etPrompt.getText().toString());
                etPrompt.setSelection(etPrompt.getText().length());
            }
        });
        chipFreeRam.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleAiRam();
            }
        });

        // MTG tab controls
        btnPasteMtg.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pasteInto(etMtgSearch); } });
        btnMtgSearch.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { runMtgSearch(); } });
        etMtgSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    runMtgSearch();
                    return true;
                }
                return false;
            }
        });
        btnMtgUpdateQuick.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmAndRunMtgUpdate(); } });
        lvMtgResults.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < mtgResults.size()) {
                    showMtgCardDialog(mtgResults.get(position));
                }
            }
        });

        // Decks tab controls
        btnSelectDeck.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeckPickerDialog(); } });
        btnNewDeck.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showCreateDeckDialog(); } });
        btnDeckSuggest.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeckSuggestDialog(); } });
        btnDeckImport.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showImportDecklistDialog(); } });
        btnDeckCopy.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { copyCurrentDecklist(); } });
        btnDeckDelete.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmDeleteCurrentDeck(); } });
        lvDeckCards.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < currentDeckCards.size()) {
                    showDeckCardActionDialog(currentDeckCards.get(position));
                }
            }
        });

        // Life counter controls (Extra #3)
        btnLifePlayers.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lifePlayerCount = (lifePlayerCount == 2) ? 3 : (lifePlayerCount == 3 ? 4 : 2);
                btnLifePlayers.setText(lifePlayerCount + "P");
                renderLifePlayers();
            }
        });
        btnLifeStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lifeStartAmount = (lifeStartAmount == 40) ? 20 : 40;
                resetLifeTotals();
            }
        });
        btnLifeReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resetLifeTotals();
            }
        });
        btnCoin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean heads = random.nextBoolean();
                tvDiceResult.setText(heads
                        ? i18n.t("Coin: HEADS", "Moneda: CARA")
                        : i18n.t("Coin: TAILS", "Moneda: CRUZ"));
            }
        });
        btnD6.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int r = random.nextInt(6) + 1;
                tvDiceResult.setText("D6: " + r);
            }
        });
        btnD20.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int r = random.nextInt(20) + 1;
                tvDiceResult.setText("D20: " + r);
            }
        });

        // Settings controls
        btnToggleRam.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleAiRam(); } });
        btnImportGguf.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pickFile(REQ_PICK_GGUF); } });
        btnSaveAiSettings.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { saveAiSettings(); } });
        btnSettingsMtgUpdate.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmAndRunMtgUpdate(); } });
        btnSetPin.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSetPinDialog(); } });
        btnDisablePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sec.disablePin();
                toast(i18n.t("Daily PIN disabled.", "PIN diario desactivado."));
            }
        });
        btnExportBackup.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { exportBackupFile(); } });
        btnImportBackup.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pickFile(REQ_PICK_BACKUP); } });
        btnDeleteAllChats.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmDeleteAllChats(); } });

        // Extra #4: Text Size Slider (12sp..22sp)
        sbTextSize.setProgress(Math.max(0, Math.min(10, Math.round(textSizeSp - 12f))));
        sbTextSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                textSizeSp = 12f + progress;
                tvTextSizeLabel.setText(i18n.t("Text Size (A- / A+): ", "Tamaño de Texto (A- / A+): ") + (int) textSizeSp + "sp");
                chatAdapter.setTextSizeSp(textSizeSp);
                prefs.edit().putFloat(KEY_TEXT_SIZE, textSizeSp).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        spAutoLock.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (settingAutoLockSpinner) return;
                long[] vals = new long[]{
                        SecurityManager.AUTOLOCK_IMMEDIATE,
                        SecurityManager.AUTOLOCK_1_MIN,
                        SecurityManager.AUTOLOCK_5_MIN,
                        SecurityManager.AUTOLOCK_15_MIN,
                        SecurityManager.AUTOLOCK_NEVER
                };
                if (pos >= 0 && pos < vals.length) {
                    sec.setAutoLockMs(vals[pos]);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    // ==================== LOCK & ACTIVATION ====================

    private void showLockIfNeeded() {
        if (sec.needsLockScreen()) {
            layoutMainApp.setVisibility(View.GONE);
            layoutLockOverlay.setVisibility(View.VISIBLE);
            etLockInput.setText("");
            tvLockError.setText("");
            if (!sec.isActivated()) {
                etLockInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                tvLockSubtitle.setText(i18n.t(
                        "One-Time Activation Code Required\n(Strictly Case-Sensitive)",
                        "Código de Activación Único Requerido\n(Distingue Mayúsculas y Minúsculas)"
                ));
                etLockInput.setHint(i18n.t("Activation Code", "Código de Activación"));
                btnUnlock.setText(i18n.t("Activate Tlamatini", "Activar Tlamatini"));
            } else {
                etLockInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                tvLockSubtitle.setText(i18n.t("Enter Daily PIN", "Ingresa tu PIN Diario"));
                etLockInput.setHint("PIN");
                btnUnlock.setText(i18n.t("Unlock", "Desbloquear"));
            }
        } else {
            layoutLockOverlay.setVisibility(View.GONE);
            layoutMainApp.setVisibility(View.VISIBLE);
            ensurePostUnlockInit();
        }
    }

    private void handleUnlockAttempt() {
        String entered = etLockInput.getText().toString();
        if (!sec.isActivated()) {
            if (sec.tryActivate(entered)) {
                hideKeyboard();
                tvLockError.setText("");
                showLockIfNeeded();
            } else {
                tvLockError.setText(i18n.t(
                        "Invalid code. Check exact uppercase & lowercase letters.",
                        "Código incorrecto. Verifica mayúsculas y minúsculas exactas."
                ));
            }
        } else {
            if (sec.verifyPin(entered)) {
                hideKeyboard();
                tvLockError.setText("");
                showLockIfNeeded();
            } else {
                tvLockError.setText(i18n.t("Incorrect PIN.", "PIN incorrecto."));
            }
        }
    }

    private void ensurePostUnlockInit() {
        if (postUnlockInitialized) return;
        postUnlockInitialized = true;

        appDb = new AppDatabase(this, sec);
        loadOrCreateInitialChat();
        refreshDeckView();
        renderLifePlayers();
        refreshSettingsFields();

        // Extract preloaded MTG DB + load crash-safe AI model in background
        setStatus(i18n.t("Preparing MTG DB & Offline AI...", "Preparando Base MTG e IA Offline..."));
        new Thread(new Runnable() {
            @Override
            public void run() {
                mtgDb.ensureReady();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshMtgInfoLabels();
                        runMtgSearch();
                    }
                });
                loadAiModelInternal();
            }
        }).start();
    }

    // ==================== BILINGUAL EN / ES ====================

    private void toggleLanguage() {
        i18n.setLang(i18n.isEs() ? I18n.LANG_EN : I18n.LANG_ES);
        prefs.edit().putString(KEY_LANG, i18n.getLang()).apply();
        applyLanguage();
        if (layoutLockOverlay.getVisibility() == View.VISIBLE) {
            showLockIfNeeded();
        }
    }

    private void applyLanguage() {
        btnLangToggle.setText(i18n.isEs() ? "ES ✓" : "EN ✓");
        btnLockHeader.setText(i18n.t("Lock", "Bloquear"));

        navChats.setText(i18n.t("Chats", "Chats"));
        navMtg.setText("MTG");
        navDecks.setText(i18n.t("Decks", "Mazos"));
        navLife.setText(i18n.t("Life", "Vida"));
        navSettings.setText(i18n.t("Settings", "Ajustes"));

        btnNewChat.setText(i18n.t("+ New", "+ Nuevo"));
        btnMemory.setText(i18n.t("Memory", "Memoria"));
        chipExplainCard.setText(i18n.t("Explain Card", "Explicar Carta"));
        chipDeckIdeas.setText(i18n.t("Deck Ideas", "Ideas de Mazo"));
        chipTranslate.setText(i18n.t("Translate EN↔ES", "Traducir EN↔ES"));
        btnPasteChat.setText(i18n.t("Paste", "Pegar"));
        etPrompt.setHint(i18n.t("Ask anything offline...", "Pregunta lo que quieras sin internet..."));
        btnSend.setText(i18n.t("Send", "Enviar"));
        btnStop.setText(i18n.t("Stop", "Parar"));
        chatAdapter.setCopyLabel(i18n.t("Copy", "Copiar"));

        etMtgSearch.setHint(i18n.t("Search MTG card or text...", "Buscar carta MTG o texto..."));
        btnPasteMtg.setText(i18n.t("Paste", "Pegar"));
        btnMtgSearch.setText(i18n.t("Search", "Buscar"));
        btnMtgUpdateQuick.setText(i18n.t("Update DB", "Actualizar"));

        btnNewDeck.setText(i18n.t("+ Deck", "+ Mazo"));
        btnDeckSuggest.setText(i18n.t("Suggest Cards", "Sugerir Cartas"));
        btnDeckImport.setText(i18n.t("Import List", "Importar Lista"));
        btnDeckCopy.setText(i18n.t("Copy List", "Copiar Lista"));
        btnDeckDelete.setText(i18n.t("Delete Deck", "Borrar Mazo"));

        btnLifeStart.setText(lifeStartAmount + " " + i18n.t("Life", "Vida"));
        btnLifeReset.setText(i18n.t("Reset", "Reiniciar"));
        btnCoin.setText(i18n.t("Coin", "Moneda"));

        tvSecAiTitle.setText(i18n.t("AI Engine & RAM Control", "Motor IA y Control de RAM"));
        btnImportGguf.setText(i18n.t("Import .gguf", "Importar .gguf"));
        tvLblSysPrompt.setText(i18n.t("System Prompt (Uncensored)", "Prompt del Sistema (Sin Censura)"));
        tvLblMaxTok.setText(i18n.t("Max Tokens", "Máx Tokens"));
        tvLblTemp.setText(i18n.t("Temp", "Temp"));
        tvLblCtx.setText(i18n.t("Context", "Contexto"));
        btnSaveAiSettings.setText(i18n.t("Save AI Settings", "Guardar Ajustes IA"));
        tvTextSizeLabel.setText(i18n.t("Text Size (A- / A+): ", "Tamaño de Texto (A- / A+): ") + (int) textSizeSp + "sp");
        tvSecMtgTitle.setText(i18n.t("MTG Offline Database", "Base de Datos MTG Offline"));
        btnSettingsMtgUpdate.setText(i18n.t("Update MTG Database (Online)", "Actualizar Base MTG (Internet)"));
        tvSecPinTitle.setText(i18n.t("PIN Lock & Auto-Lock", "Bloqueo PIN y Auto-Bloqueo"));
        btnSetPin.setText(i18n.t("Set / Change PIN", "Crear / Cambiar PIN"));
        btnDisablePin.setText(i18n.t("Disable PIN", "Desactivar PIN"));
        tvAutoLockLabel.setText(i18n.t("Auto-Lock Timer", "Temporizador Auto-Bloqueo"));
        tvSecBackupTitle.setText(i18n.t("Backup & Data", "Respaldo y Datos"));
        btnExportBackup.setText(i18n.t("Export Backup", "Exportar Respaldo"));
        btnImportBackup.setText(i18n.t("Restore Backup", "Restaurar Respaldo"));
        btnDeleteAllChats.setText(i18n.t("Delete All Chats", "Borrar Todos los Chats"));

        settingAutoLockSpinner = true;
        String[] lockLabels = new String[]{
                i18n.t("Immediate", "Inmediato"),
                i18n.t("1 minute", "1 minuto"),
                i18n.t("5 minutes", "5 minutos"),
                i18n.t("15 minutes", "15 minutos"),
                i18n.t("Never", "Nunca")
        };
        spAutoLock.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, lockLabels));
        long cur = sec.getAutoLockMs();
        int idx = (cur == SecurityManager.AUTOLOCK_IMMEDIATE) ? 0
                : (cur == SecurityManager.AUTOLOCK_1_MIN) ? 1
                : (cur == SecurityManager.AUTOLOCK_5_MIN) ? 2
                : (cur == SecurityManager.AUTOLOCK_15_MIN) ? 3 : 4;
        spAutoLock.setSelection(idx);
        settingAutoLockSpinner = false;

        updateRamButtonsText();
        refreshMtgInfoLabels();
        renderLifePlayers();
    }

    private void selectTab(int tab) {
        currentTab = tab;
        tabChats.setVisibility(tab == TAB_CHATS ? View.VISIBLE : View.GONE);
        tabMtg.setVisibility(tab == TAB_MTG ? View.VISIBLE : View.GONE);
        tabDecks.setVisibility(tab == TAB_DECKS ? View.VISIBLE : View.GONE);
        tabLife.setVisibility(tab == TAB_LIFE ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        int active = Color.parseColor("#2ECC71");
        int idle = Color.parseColor("#9FB0C0");
        navChats.setTextColor(tab == TAB_CHATS ? active : idle);
        navMtg.setTextColor(tab == TAB_MTG ? active : idle);
        navDecks.setTextColor(tab == TAB_DECKS ? active : idle);
        navLife.setTextColor(tab == TAB_LIFE ? active : idle);
        navSettings.setTextColor(tab == TAB_SETTINGS ? active : idle);

        if (tab == TAB_SETTINGS) {
            refreshSettingsFields();
        } else if (tab == TAB_DECKS) {
            refreshDeckView();
        }
    }

    // ==================== AI MODEL & RAM CONTROL ====================

    private void loadAiModelInternal() {
        if (!LlamaEngine.isNativeLibraryAvailable()) {
            setStatus(i18n.t("Native AI lib missing", "Falta biblioteca nativa IA"));
            return;
        }
        isModelLoading = true;
        updateSendControls();
        setStatus(i18n.t("Loading offline AI...", "Cargando IA offline..."));

        File modelFile = resolveModelFile();
        if (modelFile == null || !modelFile.exists()) {
            isModelLoading = false;
            setStatus(i18n.t("No AI model • MTG DB Ready", "Sin modelo IA • Base MTG Lista"));
            updateSendControls();
            return;
        }

        // Crash-safe low-RAM threads & batch for 1 GB RAM devices (avoids big.LITTLE spinlock stalls)
        int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors()));
        boolean ok = engine.nativeLoadModel(modelFile.getAbsolutePath(), ctxSize, threads, 32);
        isModelLoading = false;

        if (ok) {
            activeModelPath = modelFile.getAbsolutePath();
            MtgDatabase.DbStats st = mtgDb.getStats();
            setStatus("OFFLINE • " + activeModelName + " • MTG (" + st.cardCount + ")");
        } else {
            setStatus(i18n.t("AI load failed (low RAM?) • MTG DB Ready", "Error cargando IA (poca RAM) • MTG Lista"));
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                updateSendControls();
                updateRamButtonsText();
                refreshSettingsFields();
            }
        });
    }

    private File resolveModelFile() {
        if (activeModelPath != null && activeModelPath.length() > 0) {
            File f = new File(activeModelPath);
            if (f.exists() && f.length() > 1024 * 1024) return f;
        }
        File outFile = new File(getFilesDir(), BUNDLED_MODEL_ASSET);
        if (outFile.exists() && outFile.length() > 1024 * 1024) {
            activeModelName = "SmolLM2-360M (bundled)";
            return outFile;
        }
        try {
            InputStream in = getAssets().open(BUNDLED_MODEL_ASSET);
            setStatus(i18n.t("First launch: extracting AI model...", "Primer inicio: extrayendo modelo IA..."));
            OutputStream out = new FileOutputStream(outFile);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            out.close();
            in.close();
            activeModelName = "SmolLM2-360M (bundled)";
            return outFile;
        } catch (Exception e) {
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            return null;
        }
    }

    // Extra #7: Free RAM Button
    private void toggleAiRam() {
        if (isGenerating || isModelLoading) return;
        if (engine.nativeIsLoaded()) {
            engine.nativeStop();
            engine.nativeUnload();
            System.gc();
            setStatus(i18n.t("RAM Freed • AI Unloaded • MTG DB Ready", "RAM Liberada • IA Descargada • MTG Lista"));
            toast(i18n.t("AI unloaded — RAM freed!", "¡IA descargada — RAM liberada!"));
            updateRamButtonsText();
            updateSendControls();
        } else {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    loadAiModelInternal();
                }
            }).start();
        }
    }

    private void updateRamButtonsText() {
        boolean loaded = engine != null && engine.nativeIsLoaded();
        String label = loaded
                ? i18n.t("Free RAM (Unload AI)", "Liberar RAM (Descargar IA)")
                : i18n.t("Reload AI Model", "Recargar Modelo IA");
        btnToggleRam.setText(label);
        chipFreeRam.setText(loaded ? i18n.t("Free RAM", "Liberar RAM") : i18n.t("Load AI", "Cargar IA"));
    }

    // ==================== MULTI-CHAT & LONG-TERM MEMORY ====================

    private void loadOrCreateInitialChat() {
        long savedId = prefs.getLong(KEY_ACTIVE_CHAT, -1);
        List<AppDatabase.ChatThread> chats = appDb.listChats();
        AppDatabase.ChatThread selected = null;
        for (AppDatabase.ChatThread t : chats) {
            if (t.id == savedId) {
                selected = t;
                break;
            }
        }
        if (selected == null && !chats.isEmpty()) {
            selected = chats.get(0);
        }
        if (selected == null) {
            startNewChat();
        } else {
            openChat(selected.id, selected.title);
        }
    }

    private void startNewChat() {
        String title = i18n.t("New Chat", "Nuevo Chat");
        long id = appDb.createChat(title);
        String welcome = i18n.t(
                "Tlamatini Ready (100% Offline • Uncensored)\n\n• Ask any MTG card or ruling — verified directly from Scryfall Local DB (zero hallucinations).\n• Use 'Memory' to save facts I should remember across chats.\n• Tap Copy on any bubble or Paste in the input bar.",
                "Tlamatini Listo (100% Offline • Sin Censura)\n\n• Pregunta por cualquier carta o regla de MTG — verificado directo en la Base Local Scryfall (cero inventos).\n• Usa 'Memoria' para guardar datos que recordaré entre chats.\n• Toca Copiar en cualquier mensaje o Pegar en la barra."
        );
        appDb.addMessage(id, ChatMessage.ROLE_ASSISTANT, welcome);
        openChat(id, title);
    }

    private void openChat(long chatId, String title) {
        currentChatId = chatId;
        prefs.edit().putLong(KEY_ACTIVE_CHAT, chatId).apply();
        btnChatList.setText("▼ " + title);
        messages.clear();
        messages.addAll(appDb.getMessages(chatId));
        chatAdapter.notifyDataSetChanged();
        scrollToBottom();
    }

    private void showChatsManagerDialog() {
        final List<AppDatabase.ChatThread> chats = appDb.listChats();
        String[] titles = new String[chats.size()];
        for (int i = 0; i < chats.size(); i++) {
            titles[i] = (chats.get(i).id == currentChatId ? "● " : "") + chats.get(i).title;
        }
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Saved Chats (Tap to open)", "Chats Guardados (Toca para abrir)"))
                .setItems(titles, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AppDatabase.ChatThread chosen = chats.get(which);
                        openChat(chosen.id, chosen.title);
                    }
                })
                .setPositiveButton(i18n.t("+ New Chat", "+ Nuevo Chat"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        startNewChat();
                    }
                })
                .setNeutralButton(i18n.t("Rename", "Renombrar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        showRenameCurrentChatDialog();
                    }
                })
                .setNegativeButton(i18n.t("Delete Current", "Borrar Actual"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        appDb.deleteChat(currentChatId);
                        loadOrCreateInitialChat();
                        toast(i18n.t("Chat deleted.", "Chat eliminado."));
                    }
                })
                .show();
    }

    private void showRenameCurrentChatDialog() {
        final EditText input = new EditText(this);
        input.setHint(i18n.t("Chat title", "Nombre del chat"));
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Rename Chat", "Renombrar Chat"))
                .setView(input)
                .setPositiveButton(i18n.t("Save", "Guardar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String t = input.getText().toString().trim();
                        if (t.length() > 0) {
                            appDb.renameChat(currentChatId, t);
                            btnChatList.setText("▼ " + t);
                        }
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    private void showMemoryDialog() {
        final List<AppDatabase.MemoryNote> notes = appDb.listMemories();
        String[] items = new String[notes.size()];
        for (int i = 0; i < notes.size(); i++) {
            items[i] = "• " + notes.get(i).note + "  [×]";
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(i18n.t("Long-Term Memory (Tap to delete)", "Memoria a Largo Plazo (Toca para borrar)"))
                .setPositiveButton(i18n.t("+ Add Memory", "+ Agregar Memoria"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        showAddMemoryDialog();
                    }
                })
                .setNegativeButton(i18n.t("Close", "Cerrar"), null);

        if (items.length == 0) {
            b.setMessage(i18n.t(
                    "No memory notes yet. Save preferences or facts (e.g. 'I play Green/Black Commander') so Tlamatini remembers them across all chats.",
                    "Aún no hay notas de memoria. Guarda preferencias o datos (ej. 'Juego Commander Verde/Negro') para que Tlamatini los recuerde en todos los chats."
            ));
        } else {
            b.setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    appDb.deleteMemory(notes.get(which).id);
                    toast(i18n.t("Memory deleted.", "Memoria eliminada."));
                    showMemoryDialog();
                }
            });
        }
        b.show();
    }

    private void showAddMemoryDialog() {
        final EditText input = new EditText(this);
        input.setHint(i18n.t("e.g., My favorite format is Commander", "ej., Mi formato favorito es Commander"));
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Add Memory Note", "Agregar Nota de Memoria"))
                .setView(input)
                .setPositiveButton(i18n.t("Save", "Guardar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String n = input.getText().toString().trim();
                        if (n.length() > 0) {
                            appDb.addMemory(n);
                            toast(i18n.t("Saved to memory!", "¡Guardado en memoria!"));
                        }
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    // ==================== CHAT SEND + STRICT MTG ANTI-HALLUCINATION ====================

    private void sendMessage() {
        final String userText = etPrompt.getText().toString().trim();
        if (userText.length() == 0 || isGenerating || isModelLoading) return;

        etPrompt.setText("");
        hideKeyboard();

        // Auto-title brand new chat from first user message
        if (messages.size() <= 1) {
            String autoTitle = userText.length() > 28 ? userText.substring(0, 28) + "…" : userText;
            appDb.renameChat(currentChatId, autoTitle);
            btnChatList.setText("▼ " + autoTitle);
        }

        ChatMessage userMsg = new ChatMessage(ChatMessage.ROLE_USER, userText);
        userMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_USER, userText);
        messages.add(userMsg);
        chatAdapter.notifyDataSetChanged();
        scrollToBottom();

        // Step 1: Check verified offline Scryfall MTG database FIRST!
        final List<MtgDatabase.Card> matchedCards = mtgDb.findCardsInPrompt(userText);
        final boolean isMtgAsk = MtgDatabase.looksLikeMtgQuery(userText);

        // STRICT ZERO-HALLUCINATION RULE FOR MTG:
        // If user asked about a specific MTG card/ruling that is NOT in our local Scryfall DB,
        // block the AI from guessing and instruct them to update the internal MTG database.
        if (isMtgAsk && matchedCards.isEmpty()) {
            String notFound = i18n.mtgNotFoundMessage();
            ChatMessage replyMsg = new ChatMessage(ChatMessage.ROLE_ASSISTANT, notFound);
            replyMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_ASSISTANT, notFound);
            messages.add(replyMsg);
            chatAdapter.notifyDataSetChanged();
            scrollToBottom();
            return;
        }

        // Build verified Scryfall card context block (shown verbatim to user + grounded into AI)
        final StringBuilder verifiedHeader = new StringBuilder();
        final StringBuilder verifiedContextForAi = new StringBuilder();
        if (!matchedCards.isEmpty()) {
            for (MtgDatabase.Card card : matchedCards) {
                List<MtgDatabase.Ruling> rulings = mtgDb.getRulings(card.oracleId);
                verifiedHeader.append(card.formatCardSummary(rulings)).append("\n\n");
                verifiedContextForAi.append("CARD: ").append(card.name)
                        .append(" | Mana: ").append(card.manaCost)
                        .append(" | Type: ").append(card.typeLine)
                        .append(" | Text: ").append(card.oracleText);
                if (!rulings.isEmpty()) {
                    verifiedContextForAi.append(" | Ruling: ").append(rulings.get(0).comment);
                }
                verifiedContextForAi.append("\n");
            }
        }

        // If AI is unloaded (e.g. user pressed Free RAM), still deliver verified MTG data instantly!
        if (!engine.nativeIsLoaded()) {
            String outText = verifiedHeader.length() > 0
                    ? verifiedHeader.toString().trim()
                    : i18n.t(
                            "AI model is currently unloaded to save RAM. Tap 'Load AI' above or in Settings to chat.",
                            "El modelo IA está descargado para ahorrar RAM. Toca 'Cargar IA' arriba o en Ajustes para chatear."
                    );
            ChatMessage replyMsg = new ChatMessage(ChatMessage.ROLE_ASSISTANT, outText);
            replyMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_ASSISTANT, outText);
            messages.add(replyMsg);
            chatAdapter.notifyDataSetChanged();
            scrollToBottom();
            return;
        }

        final String prefixText = verifiedHeader.length() > 0
                ? verifiedHeader.toString() + "———\n"
                : "";
        final ChatMessage assistantMsg = new ChatMessage(ChatMessage.ROLE_ASSISTANT, prefixText);
        assistantMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_ASSISTANT, prefixText);
        messages.add(assistantMsg);
        chatAdapter.notifyDataSetChanged();
        scrollToBottom();

        final String fullPrompt = buildChatMlPrompt(verifiedContextForAi.toString());
        isGenerating = true;
        updateSendControls();
        setStatus(i18n.t("Thinking offline...", "Pensando sin conexión..."));

        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder reply = new StringBuilder(prefixText);
                final long startMs = System.currentTimeMillis();
                int count = -99;
                String crashError = null;

                try {
                    count = engine.nativeGenerate(
                            fullPrompt,
                            maxTokens,
                            temperature,
                            0.9f,
                            40,
                            1.12f,
                            new LlamaEngine.TokenCallback() {
                                @Override
                                public void onToken(String token) {
                                    reply.append(token);
                                    final String current = reply.toString();
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            assistantMsg.text = current;
                                            chatAdapter.notifyDataSetChanged();
                                            scrollToBottom();
                                        }
                                    });
                                }

                                @Override
                                public void onStatus(String status) {
                                    setStatus(status);
                                }
                            }
                    );
                } catch (Throwable t) {
                    crashError = t.getClass().getSimpleName() + ": " + t.getMessage();
                }

                String finalText = reply.toString().trim();
                if (count < 0 || crashError != null) {
                    String errDetail = (crashError != null) ? crashError : engine.nativeGetLastError();
                    finalText = i18n.t(
                            "[Error generating reply: " + (errDetail != null && errDetail.length() > 0 ? errDetail : ("code " + count)) + "]",
                            "[Error al generar respuesta: " + (errDetail != null && errDetail.length() > 0 ? errDetail : ("código " + count)) + "]"
                    );
                } else if (finalText.length() == 0) {
                    finalText = i18n.t("[No output]", "[Sin respuesta]");
                }

                final String finalOut = finalText;
                appDb.updateMessage(assistantMsg.id, finalOut);

                final long elapsedSec = Math.max(1L, (System.currentTimeMillis() - startMs) / 1000L);
                isGenerating = false;

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        assistantMsg.text = finalOut;
                        chatAdapter.notifyDataSetChanged();
                        updateSendControls();
                    }
                });

                if (count >= 0 && crashError == null) {
                    double tps = (double) count / (double) elapsedSec;
                    setStatus(String.format(Locale.US, "OFFLINE • %d tok (%.1f tok/s)", count, tps));
                } else {
                    setStatus(i18n.t("Generation error", "Error al generar"));
                }
            }
        }).start();
    }

    private String buildChatMlPrompt(String verifiedMtgContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("<|im_start|>system\n");
        String effectiveSys = (systemPrompt != null && systemPrompt.trim().length() > 0)
                ? systemPrompt.trim()
                : i18n.defaultSystemPrompt();
        sb.append(effectiveSys);

        // Inject concise long-term memory notes
        List<AppDatabase.MemoryNote> mems = appDb.listMemories();
        if (!mems.isEmpty()) {
            sb.append("\nMemory:");
            int maxMem = Math.min(mems.size(), 4);
            for (int i = 0; i < maxMem; i++) {
                sb.append(" ").append(mems.get(i).note).append(".");
            }
        }

        // Inject verified Scryfall card text when present
        if (verifiedMtgContext != null && verifiedMtgContext.length() > 0) {
            sb.append("\nMTG DB:\n").append(verifiedMtgContext);
        }
        sb.append("<|im_end|>\n");

        // Keep last 3 messages max & skip the welcome tip so "hello" prefills fast
        int startIdx = Math.max(0, messages.size() - 4);
        for (int i = startIdx; i < messages.size() - 1; i++) {
            ChatMessage m = messages.get(i);
            String txt = m.text;
            if (m.role == ChatMessage.ROLE_ASSISTANT &&
                    (txt.startsWith("Tlamatini Ready") || txt.startsWith("Tlamatini Listo"))) {
                continue;
            }
            if (txt.length() > 220) {
                txt = txt.substring(0, 220);
            }
            if (m.role == ChatMessage.ROLE_USER) {
                sb.append("<|im_start|>user\n").append(txt).append("<|im_end|>\n");
            } else if (txt.length() > 0) {
                sb.append("<|im_start|>assistant\n").append(txt).append("<|im_end|>\n");
            }
        }
        sb.append("<|im_start|>assistant\n");
        return sb.toString();
    }

    // ==================== MTG TAB ====================

    private void refreshMtgInfoLabels() {
        if (mtgDb == null) return;
        MtgDatabase.DbStats st = mtgDb.getStats();
        String info = i18n.t(
                "Internal Scryfall DB: " + st.cardCount + " cards • " + st.rulingCount + " rulings (Updated: " + st.updatedAt + ")",
                "Base Scryfall Interna: " + st.cardCount + " cartas • " + st.rulingCount + " reglas (Act.: " + st.updatedAt + ")"
        );
        tvSettingsMtgInfo.setText(info);
        if (tvMtgStatus.getText().length() == 0) {
            tvMtgStatus.setText(info);
        }
    }

    private void runMtgSearch() {
        hideKeyboard();
        final String query = etMtgSearch.getText().toString().trim();
        final String fmt = spMtgFormat.getSelectedItem() != null ? spMtgFormat.getSelectedItem().toString() : "All";
        final String col = spMtgColor.getSelectedItem() != null ? spMtgColor.getSelectedItem().toString() : "ALL";

        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<MtgDatabase.Card> found = mtgDb.searchCards(query, fmt, col, 60);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        mtgResults.clear();
                        mtgDisplayList.clear();
                        mtgResults.addAll(found);
                        for (MtgDatabase.Card c : found) {
                            String line = c.name + (c.manaCost.length() > 0 ? "  " + c.manaCost : "") + "\n" + c.typeLine;
                            mtgDisplayList.add(line);
                        }
                        mtgListAdapter.notifyDataSetChanged();
                        if (found.isEmpty() && query.length() > 0) {
                            tvMtgStatus.setText(i18n.mtgNotFoundMessage());
                        } else {
                            MtgDatabase.DbStats st = mtgDb.getStats();
                            tvMtgStatus.setText(i18n.t(
                                    "Showing " + found.size() + " of " + st.cardCount + " verified cards",
                                    "Mostrando " + found.size() + " de " + st.cardCount + " cartas verificadas"
                            ));
                        }
                    }
                });
            }
        }).start();
    }

    private void showMtgCardDialog(final MtgDatabase.Card card) {
        final List<MtgDatabase.Ruling> rulings = mtgDb.getRulings(card.oracleId);
        final String fullText = card.formatCardSummary(rulings);

        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setPadding(24, 18, 24, 18);
        tv.setText(fullText);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        tv.setTextColor(Color.parseColor("#F0F4F8"));
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle(card.name)
                .setView(sv)
                .setPositiveButton(i18n.t("+ Add to Deck", "+ Agregar al Mazo"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        addCardToActiveOrChooseDeck(card.name);
                    }
                })
                .setNeutralButton(i18n.t("Copy", "Copiar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        copyToClipboard(fullText);
                        toast(i18n.t("Card & rulings copied!", "¡Carta y reglas copiadas!"));
                    }
                })
                .setNegativeButton(i18n.t("Ask AI", "Preguntar IA"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        selectTab(TAB_CHATS);
                        etPrompt.setText(i18n.t(
                                "Explain \"" + card.name + "\" and how to play it",
                                "Explica \"" + card.name + "\" y cómo jugarla"
                        ));
                    }
                })
                .show();
    }

    private void confirmAndRunMtgUpdate() {
        if (isMtgUpdating) {
            toast(i18n.t("Update already running...", "Actualización en curso..."));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Update MTG Database Online?", "¿Actualizar Base MTG por Internet?"))
                .setMessage(i18n.t(
                        "Connects to Scryfall official API now to download the latest Oracle Cards & Rulings (~30 MB). Takes 1–3 minutes.",
                        "Se conectará ahora a la API oficial de Scryfall para descargar las últimas cartas y reglas (~30 MB). Toma 1–3 minutos."
                ))
                .setPositiveButton(i18n.t("Update Now", "Actualizar Ahora"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        runOnlineMtgUpdate();
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    private void runOnlineMtgUpdate() {
        isMtgUpdating = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = mtgDb.updateFromScryfallOnline(new MtgDatabase.UpdateProgress() {
                    @Override
                    public void onProgress(final String status) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                tvStatus.setText("MTG: " + status);
                                tvMtgStatus.setText(status);
                                tvSettingsMtgInfo.setText(status);
                            }
                        });
                    }
                });
                isMtgUpdating = false;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshMtgInfoLabels();
                        runMtgSearch();
                        toast(ok
                                ? i18n.t("MTG Database updated!", "¡Base MTG actualizada!")
                                : i18n.t("MTG update failed. Check Wi-Fi.", "Error al actualizar MTG. Revisa tu Wi-Fi."));
                    }
                });
            }
        }).start();
    }

    // ==================== DECK BUILDER TAB ====================

    private void refreshDeckView() {
        if (appDb == null) return;
        List<AppDatabase.Deck> decks = appDb.listDecks();
        long savedDeck = prefs.getLong(KEY_ACTIVE_DECK, -1);
        AppDatabase.Deck active = null;
        for (AppDatabase.Deck d : decks) {
            if (d.id == savedDeck) {
                active = d;
                break;
            }
        }
        if (active == null && !decks.isEmpty()) {
            active = decks.get(0);
        }
        if (active == null) {
            currentDeckId = -1;
            btnSelectDeck.setText(i18n.t("No Deck (Tap + Deck)", "Sin Mazo (Toca + Mazo)"));
            tvDeckSummary.setText(i18n.t("Create a deck to get verified suggestions & build offline.", "Crea un mazo para recibir sugerencias verificadas sin internet."));
            currentDeckCards.clear();
            deckDisplayList.clear();
            deckListAdapter.notifyDataSetChanged();
            return;
        }
        currentDeckId = active.id;
        prefs.edit().putLong(KEY_ACTIVE_DECK, currentDeckId).apply();
        btnSelectDeck.setText("▼ " + active.name);
        tvDeckSummary.setText(active.format.toUpperCase(Locale.US) + " • " + active.colors + " • "
                + active.totalCards + " " + i18n.t("cards", "cartas"));

        currentDeckCards.clear();
        currentDeckCards.addAll(appDb.getDeckCards(currentDeckId));
        deckDisplayList.clear();
        for (AppDatabase.DeckEntry e : currentDeckCards) {
            deckDisplayList.add(e.qty + "x  " + e.cardName);
        }
        deckListAdapter.notifyDataSetChanged();
    }

    private void showDeckPickerDialog() {
        final List<AppDatabase.Deck> decks = appDb.listDecks();
        if (decks.isEmpty()) {
            showCreateDeckDialog();
            return;
        }
        String[] names = new String[decks.size()];
        for (int i = 0; i < decks.size(); i++) {
            AppDatabase.Deck d = decks.get(i);
            names[i] = d.name + " (" + d.format + ", " + d.colors + ", " + d.totalCards + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Select Deck", "Seleccionar Mazo"))
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        prefs.edit().putLong(KEY_ACTIVE_DECK, decks.get(which).id).apply();
                        refreshDeckView();
                    }
                })
                .show();
    }

    private void showCreateDeckDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 16, 24, 8);

        final EditText etName = new EditText(this);
        etName.setHint(i18n.t("Deck Name", "Nombre del Mazo"));
        box.addView(etName);

        final Spinner spFmt = new Spinner(this);
        final String[] fmts = new String[]{"commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"};
        spFmt.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, fmts));
        box.addView(spFmt);

        final EditText etColors = new EditText(this);
        etColors.setHint(i18n.t("Colors e.g. BG, UR, WUBRG", "Colores ej. BG, UR, WUBRG"));
        etColors.setText("BG");
        box.addView(etColors);

        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Create New Deck", "Crear Nuevo Mazo"))
                .setView(box)
                .setPositiveButton(i18n.t("Create", "Crear"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String name = etName.getText().toString().trim();
                        if (name.length() == 0) name = "My Deck";
                        String fmt = spFmt.getSelectedItem().toString();
                        String cols = etColors.getText().toString().trim().toUpperCase(Locale.US);
                        if (cols.length() == 0) cols = "WUBRG";
                        long id = appDb.createDeck(name, fmt, cols);
                        prefs.edit().putLong(KEY_ACTIVE_DECK, id).apply();
                        refreshDeckView();
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    private void addCardToActiveOrChooseDeck(String cardName) {
        if (currentDeckId <= 0) {
            long id = appDb.createDeck(i18n.t("My Deck", "Mi Mazo"), "commander", "WUBRG");
            prefs.edit().putLong(KEY_ACTIVE_DECK, id).apply();
            currentDeckId = id;
        }
        appDb.addCardToDeck(currentDeckId, cardName, 1);
        refreshDeckView();
        toast(i18n.t("Added to deck: ", "Agregada al mazo: ") + cardName);
    }

    private void showDeckCardActionDialog(final AppDatabase.DeckEntry entry) {
        String[] opts = new String[]{
                i18n.t("View Card & Rulings", "Ver Carta y Reglas"),
                i18n.t("+1 Copy", "+1 Copia"),
                i18n.t("-1 Copy (Remove)", "-1 Copia (Quitar)")
        };
        new AlertDialog.Builder(this)
                .setTitle(entry.qty + "x " + entry.cardName)
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            MtgDatabase.Card c = mtgDb.findExactByName(entry.cardName);
                            if (c != null) showMtgCardDialog(c);
                            else toast(i18n.mtgNotFoundMessage());
                        } else if (which == 1) {
                            appDb.addCardToDeck(currentDeckId, entry.cardName, 1);
                            refreshDeckView();
                        } else if (which == 2) {
                            appDb.addCardToDeck(currentDeckId, entry.cardName, -1);
                            refreshDeckView();
                        }
                    }
                })
                .show();
    }

    private void showDeckSuggestDialog() {
        if (currentDeckId <= 0) {
            toast(i18n.t("Create a deck first!", "¡Crea un mazo primero!"));
            showCreateDeckDialog();
            return;
        }
        AppDatabase.Deck active = null;
        for (AppDatabase.Deck d : appDb.listDecks()) {
            if (d.id == currentDeckId) { active = d; break; }
        }
        if (active == null) return;

        final AppDatabase.Deck targetDeck = active;
        final String[] roles = new String[]{"ramp", "removal", "draw", "lands", "creatures", "counter", "wipe"};
        String[] labels = new String[]{
                i18n.t("Ramp & Mana Rocks", "Ramp y Piedras de Maná"),
                i18n.t("Removal (Destroy / Exile)", "Removal (Destruir / Exiliar)"),
                i18n.t("Card Draw", "Robo de Cartas"),
                i18n.t("Lands", "Tierras"),
                i18n.t("Creatures", "Criaturas"),
                i18n.t("Counterspells", "Contrahechizos"),
                i18n.t("Board Wipes", "Limpia-Mesas")
        };
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Verified DB Suggestions (" + targetDeck.format + " / " + targetDeck.colors + ")",
                        "Sugerencias Verificadas (" + targetDeck.format + " / " + targetDeck.colors + ")"))
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        final List<MtgDatabase.Card> picks = mtgDb.suggestCardsForDeck(
                                targetDeck.format, targetDeck.colors, roles[which], 25
                        );
                        if (picks.isEmpty()) {
                            toast(i18n.mtgNotFoundMessage());
                            return;
                        }
                        String[] cardLabels = new String[picks.size()];
                        for (int i = 0; i < picks.size(); i++) {
                            MtgDatabase.Card c = picks.get(i);
                            cardLabels[i] = c.name + " " + c.manaCost + " — " + c.typeLine;
                        }
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(i18n.t("Tap card to add (+1)", "Toca carta para agregar (+1)"))
                                .setItems(cardLabels, new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d2, int idx) {
                                        appDb.addCardToDeck(currentDeckId, picks.get(idx).name, 1);
                                        refreshDeckView();
                                        toast(i18n.t("Added: ", "Agregada: ") + picks.get(idx).name);
                                    }
                                })
                                .setNegativeButton(i18n.t("Close", "Cerrar"), null)
                                .show();
                    }
                })
                .show();
    }

    // Extra #2: Plain-Text Decklist Import / Export
    private void showImportDecklistDialog() {
        if (currentDeckId <= 0) {
            showCreateDeckDialog();
            return;
        }
        final EditText input = new EditText(this);
        input.setMinLines(5);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setHint("1 Sol Ring\n1 Rhystic Study\n4 Lightning Bolt");
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Import Plain-Text Decklist", "Importar Lista de Mazo"))
                .setView(input)
                .setPositiveButton(i18n.t("Import & Verify", "Importar y Verificar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String raw = input.getText().toString();
                        String[] lines = raw.split("\\r?\\n");
                        Pattern p = Pattern.compile("^(\\d+)x?\\s+(.+)$");
                        int added = 0;
                        int missing = 0;
                        for (String line : lines) {
                            line = line.trim();
                            if (line.length() == 0 || line.startsWith("//") || line.startsWith("#")) continue;
                            int qty = 1;
                            String name = line;
                            Matcher m = p.matcher(line);
                            if (m.matches()) {
                                qty = Integer.parseInt(m.group(1));
                                name = m.group(2).trim();
                            }
                            MtgDatabase.Card verified = mtgDb.findExactByName(name);
                            if (verified != null) {
                                appDb.addCardToDeck(currentDeckId, verified.name, qty);
                                added += qty;
                            } else {
                                missing++;
                            }
                        }
                        refreshDeckView();
                        String msg = i18n.t(
                                "Imported " + added + " verified cards." + (missing > 0 ? " (" + missing + " not found in internal DB)" : ""),
                                "Importadas " + added + " cartas verificadas." + (missing > 0 ? " (" + missing + " no encontradas en DB interna)" : "")
                        );
                        toast(msg);
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    private void copyCurrentDecklist() {
        if (currentDeckCards.isEmpty()) {
            toast(i18n.t("Deck is empty.", "El mazo está vacío."));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (AppDatabase.DeckEntry e : currentDeckCards) {
            sb.append(e.qty).append(" ").append(e.cardName).append("\n");
        }
        copyToClipboard(sb.toString().trim());
        toast(i18n.t("Decklist copied!", "¡Lista del mazo copiada!"));
    }

    private void confirmDeleteCurrentDeck() {
        if (currentDeckId <= 0) return;
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Delete Deck?", "¿Borrar Mazo?"))
                .setPositiveButton(i18n.t("Delete", "Borrar"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        appDb.deleteDeck(currentDeckId);
                        refreshDeckView();
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    // ==================== EXTRA #3: LIFE COUNTER & DICE ====================

    private void resetLifeTotals() {
        for (int i = 0; i < 4; i++) {
            playerLife[i] = lifeStartAmount;
            playerCmdr[i] = 0;
            playerPoison[i] = 0;
        }
        btnLifeStart.setText(lifeStartAmount + " " + i18n.t("Life", "Vida"));
        tvDiceResult.setText("");
        renderLifePlayers();
    }

    private void renderLifePlayers() {
        if (containerPlayers == null) return;
        containerPlayers.removeAllViews();
        for (int i = 0; i < lifePlayerCount; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(16, 12, 16, 12);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, 10);
            card.setLayoutParams(lp);

            TextView title = new TextView(this);
            title.setText(i18n.t("Player ", "Jugador ") + (idx + 1) + "   •   "
                    + i18n.t("Life: ", "Vida: ") + playerLife[idx]);
            title.setTextColor(Color.parseColor("#2ECC71"));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
            card.addView(title);

            LinearLayout lifeRow = new LinearLayout(this);
            lifeRow.setOrientation(LinearLayout.HORIZONTAL);
            int[] deltas = new int[]{-5, -1, +1, +5};
            for (final int d : deltas) {
                Button b = new Button(this);
                b.setText(d > 0 ? ("+" + d) : String.valueOf(d));
                b.setTextColor(Color.parseColor("#F0F4F8"));
                b.setBackgroundResource(R.drawable.bg_chip);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, 96, 1f);
                blp.setMargins(4, 8, 4, 4);
                b.setLayoutParams(blp);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        playerLife[idx] += d;
                        renderLifePlayers();
                    }
                });
                lifeRow.addView(b);
            }
            card.addView(lifeRow);

            LinearLayout subRow = new LinearLayout(this);
            subRow.setOrientation(LinearLayout.HORIZONTAL);
            subRow.setGravity(Gravity.CENTER_VERTICAL);

            Button bCmdMinus = makeMiniBtn(i18n.t("Cmdr -", "Cmdr -"));
            bCmdMinus.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerCmdr[idx] = Math.max(0, playerCmdr[idx] - 1); renderLifePlayers(); } });
            Button bCmdPlus = makeMiniBtn(i18n.t("Cmdr: ", "Cmdr: ") + playerCmdr[idx] + " +");
            bCmdPlus.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerCmdr[idx]++; renderLifePlayers(); } });
            Button bPoisMinus = makeMiniBtn(i18n.t("Poison -", "Veneno -"));
            bPoisMinus.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerPoison[idx] = Math.max(0, playerPoison[idx] - 1); renderLifePlayers(); } });
            Button bPoisPlus = makeMiniBtn(i18n.t("Poison: ", "Veneno: ") + playerPoison[idx] + " +");
            bPoisPlus.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerPoison[idx]++; renderLifePlayers(); } });

            subRow.addView(bCmdMinus);
            subRow.addView(bCmdPlus);
            subRow.addView(bPoisMinus);
            subRow.addView(bPoisPlus);
            card.addView(subRow);

            containerPlayers.addView(card);
        }
    }

    private Button makeMiniBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setTextColor(Color.parseColor("#D4AF37"));
        b.setBackgroundResource(R.drawable.bg_chip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 82, 1f);
        lp.setMargins(3, 6, 3, 2);
        b.setLayoutParams(lp);
        return b;
    }

    // ==================== SETTINGS, PIN, BACKUP/RESTORE ====================

    private void refreshSettingsFields() {
        String desc = engine.nativeIsLoaded() ? engine.nativeGetModelDescription() : i18n.t("Unloaded (RAM Freed)", "Descargado (RAM Libre)");
        tvSettingsModelInfo.setText(i18n.t("Model: ", "Modelo: ") + activeModelName + "\n" + desc);
        etSettingsSysPrompt.setText(systemPrompt.length() > 0 ? systemPrompt : i18n.defaultSystemPrompt());
        etSettingsMaxTokens.setText(String.valueOf(maxTokens));
        etSettingsTemp.setText(String.valueOf(temperature));
        etSettingsCtx.setText(String.valueOf(ctxSize));
        updateRamButtonsText();
        refreshMtgInfoLabels();
    }

    private void saveAiSettings() {
        systemPrompt = etSettingsSysPrompt.getText().toString().trim();
        int oldCtx = ctxSize;
        try { maxTokens = Math.max(32, Math.min(1024, Integer.parseInt(etSettingsMaxTokens.getText().toString().trim()))); } catch (Exception ignored) { }
        try { temperature = Math.max(0.0f, Math.min(2.0f, Float.parseFloat(etSettingsTemp.getText().toString().trim()))); } catch (Exception ignored) { }
        try { ctxSize = Math.max(256, Math.min(2048, Integer.parseInt(etSettingsCtx.getText().toString().trim()))); } catch (Exception ignored) { }

        prefs.edit()
                .putString(KEY_SYS_PROMPT, systemPrompt)
                .putInt(KEY_MAX_TOKENS, maxTokens)
                .putFloat(KEY_TEMP, temperature)
                .putInt(KEY_CTX, ctxSize)
                .apply();

        toast(i18n.t("AI settings saved!", "¡Ajustes de IA guardados!"));
        if (ctxSize != oldCtx && engine.nativeIsLoaded()) {
            new Thread(new Runnable() { @Override public void run() { loadAiModelInternal(); } }).start();
        }
    }

    private void showSetPinDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint(i18n.t("Enter 4–6 digit PIN", "Ingresa PIN de 4–6 dígitos"));
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Set Daily PIN Lock", "Configurar PIN Diario"))
                .setView(input)
                .setPositiveButton(i18n.t("Save PIN", "Guardar PIN"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String p = input.getText().toString().trim();
                        if (p.length() < 4 || p.length() > 8) {
                            toast(i18n.t("PIN must be 4–8 digits.", "El PIN debe tener 4–8 dígitos."));
                            return;
                        }
                        sec.setPin(p);
                        toast(i18n.t("Daily PIN enabled!", "¡PIN diario activado!"));
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    // Extra #6: Export / Restore JSON Backup
    private void exportBackupFile() {
        try {
            String json = appDb.exportBackupJson();
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            if (dir == null) dir = getFilesDir();
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File out = new File(dir, "Tlamatini_Backup.json");
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(json.getBytes("UTF-8"));
            fos.flush();
            fos.close();

            copyToClipboard(json);
            new AlertDialog.Builder(this)
                    .setTitle(i18n.t("Backup Exported", "Respaldo Exportado"))
                    .setMessage(i18n.t(
                            "Saved to:\n" + out.getAbsolutePath() + "\n\n(Also copied to clipboard!)",
                            "Guardado en:\n" + out.getAbsolutePath() + "\n\n(¡También copiado al portapapeles!)"
                    ))
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Exception e) {
            toast(i18n.t("Backup failed: ", "Error de respaldo: ") + e.getMessage());
        }
    }

    private void confirmDeleteAllChats() {
        new AlertDialog.Builder(this)
                .setTitle(i18n.t("Delete All Chats?", "¿Borrar Todos los Chats?"))
                .setPositiveButton(i18n.t("Delete All", "Borrar Todo"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        appDb.deleteAllChats();
                        startNewChat();
                        toast(i18n.t("All chats deleted.", "Todos los chats borrados."));
                    }
                })
                .setNegativeButton(i18n.t("Cancel", "Cancelar"), null)
                .show();
    }

    // ==================== FILE PICKER (CUSTOM .GGUF & RESTORE BACKUP) ====================

    private void pickFile(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(intent, "Select file"), requestCode);
        } catch (Exception e) {
            toast(i18n.t("No file manager found.", "No se encontró explorador de archivos."));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();

        if (requestCode == REQ_PICK_GGUF) {
            importCustomGguf(uri);
        } else if (requestCode == REQ_PICK_BACKUP) {
            restoreBackupFromUri(uri);
        }
    }

    private void importCustomGguf(final Uri uri) {
        isModelLoading = true;
        updateSendControls();
        setStatus(i18n.t("Importing custom .gguf...", "Importando .gguf personalizado..."));
        new Thread(new Runnable() {
            @Override
            public void run() {
                String name = queryFileName(uri);
                File dest = new File(getFilesDir(), "imported_model.gguf");
                try {
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("Cannot open stream");
                    OutputStream out = new FileOutputStream(dest);
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    out.flush();
                    out.close();
                    in.close();
                    activeModelPath = dest.getAbsolutePath();
                    activeModelName = name;
                    prefs.edit()
                            .putString(KEY_MODEL_PATH, activeModelPath)
                            .putString(KEY_MODEL_NAME, activeModelName)
                            .apply();
                    isModelLoading = false;
                    loadAiModelInternal();
                } catch (Exception e) {
                    isModelLoading = false;
                    setStatus(i18n.t("Import failed.", "Error al importar."));
                    updateSendControls();
                }
            }
        }).start();
    }

    private void restoreBackupFromUri(final Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            int count = appDb.importBackupJson(sb.toString());
            loadOrCreateInitialChat();
            refreshDeckView();
            toast(i18n.t("Restored " + count + " items!", "¡Restaurados " + count + " elementos!"));
        } catch (Exception e) {
            toast(i18n.t("Restore failed: ", "Error al restaurar: ") + e.getMessage());
        }
    }

    private String queryFileName(Uri uri) {
        String name = "custom.gguf";
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return name;
    }

    // ==================== HELPERS ====================

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Tlamatini", text));
        }
    }

    private void pasteInto(EditText target) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (cs != null && cs.length() > 0) {
                target.setText(target.getText().toString() + cs.toString());
                target.setSelection(target.getText().length());
                return;
            }
        }
        toast(i18n.t("Clipboard is empty.", "El portapapeles está vacío."));
    }

    private void setStatus(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvStatus.setText(text);
            }
        });
    }

    private void updateSendControls() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                btnSend.setEnabled(!isGenerating && !isModelLoading);
                btnSend.setVisibility(isGenerating ? View.GONE : View.VISIBLE);
                btnStop.setVisibility(isGenerating ? View.VISIBLE : View.GONE);
            }
        });
    }

    private void scrollToBottom() {
        listView.post(new Runnable() {
            @Override
            public void run() {
                if (chatAdapter.getCount() > 0) {
                    listView.setSelection(chatAdapter.getCount() - 1);
                }
            }
        });
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) {
            if (engine != null) {
                engine.nativeStop();
                engine.nativeUnload();
            }
            if (mtgDb != null) mtgDb.close();
            if (appDb != null) appDb.close();
        }
    }
}
