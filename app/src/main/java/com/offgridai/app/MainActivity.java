package com.offgridai.app;

import android.app.ActivityManager;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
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
 * Tlamatini v2.1 — Unified Obsidian/Jade/Aztec-Gold Offline AI + Verified Scryfall MTG Companion.
 * - Custom dark dialogs everywhere (zero stock Android AlertDialogs)
 * - WhatsApp/ChatGPT-style Chats list with 1-tap delete, pin, rename, search, & smart Back button
 * - Preloaded Scryfall MTG DB + live search-as-you-type + Deck Builder with stats/mana curve
 * - Tabletop Life Counter with Keep Screen Awake & player mana-color themes
 * - Plain-language Settings with Reset to Original + Extra Instructions + Easy Presets
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREFS = "tlamatini_prefs";
    private static final String KEY_LANG = "lang";
    private static final String KEY_SYS_PROMPT = "sys_prompt";
    private static final String KEY_EXTRA_PROMPT = "extra_prompt";
    private static final String KEY_MODEL_PATH = "model_path";
    private static final String KEY_MODEL_NAME = "model_name";
    private static final String KEY_MAX_TOKENS = "max_tokens";
    private static final String KEY_TEMP = "temperature";
    private static final String KEY_CTX = "ctx_size";
    private static final String KEY_TEXT_SIZE = "text_size_sp";
    private static final String KEY_ACTIVE_DECK = "active_deck_id";
    private static final String KEY_EXTRACTED_MODEL_VER = "extracted_model_ver";
    private static final String KEY_CHAT_HISTORY = "use_chat_history";
    private static final String KEY_CPU_THREADS = "cpu_threads";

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
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingMtgSearch;

    private SharedPreferences prefs;
    private LlamaEngine engine;
    private SecurityManager sec;
    private AppDatabase appDb;
    private MtgUpdateManager updateManager;
    private MtgDatabase mtgDb;

    // Top-level containers
    private View layoutMainApp, layoutLockOverlay;
    private TextView tvLockSubtitle, tvLockError;
    private EditText etLockInput;
    private Button btnUnlock, btnLockLang;

    // Header
    private TextView tvStatus;
    private Button btnLockHeader, btnLangToggle;

    // Tabs & bottom indicators
    private View tabChats, tabMtg, tabDecks, tabLife, tabSettings;
    private View indChats, indMtg, indDecks, indLife, indSettings;
    private Button navChats, navMtg, navDecks, navLife, navSettings;
    private int currentTab = TAB_CHATS;

    // Chats List (1A) & Open Conversation (1B)
    private View viewChatsList, viewChatThread;
    private EditText etChatSearch;
    private Button btnMemoryFromList, btnNewChatHome;
    private TextView tvChatsHint;
    private ListView lvChatsList;
    private final List<AppDatabase.ChatThread> chatThreads = new ArrayList<>();
    private ChatListAdapter chatListAdapter;

    private Button btnBackToChats, btnChatHistory, btnMemoryInChat, btnSend, btnStop;
    private TextView tvActiveChatTitle;
    private ListView listView;
    private EditText etPrompt;
    private final List<ChatMessage> messages = new ArrayList<>();
    private ChatAdapter chatAdapter;
    private long currentChatId = -1;
    private boolean inConversation = false;
    private boolean useChatHistory = false; // Default: Fresh (0 old messages); ON = last 4 messages
    private volatile boolean userScrolledUp = false;
    private volatile boolean userTouchingList = false;

    // MTG Tab
    private EditText etMtgSearch;
    private Button btnMtgClearSearch, btnMtgResources, btnMtgUpdateQuick;
    private Spinner spMtgFormat, spMtgColor;
    private TextView tvMtgStatus;
    private ListView lvMtgResults;
    private final List<MtgDatabase.Card> mtgResults = new ArrayList<>();
    private MtgCardAdapter mtgCardAdapter;

    // Decks Tab
    private Button btnSelectDeck, btnNewDeck, btnDeckAddCard, btnDeckSuggest, btnDeckGuides, btnDeckAnalyzeAi;
    private Button btnDeckImport, btnDeckCopy, btnDeckDelete;
    private TextView tvDeckSummary, tvDeckCurve;
    private ListView lvDeckCards;
    private long currentDeckId = -1;
    private final List<AppDatabase.DeckEntry> currentDeckCards = new ArrayList<>();
    private DeckCardAdapter deckCardAdapter;

    // Life Counter Tab
    private Button btnLifePlayers, btnLifeStart, btnLifeAwake, btnLifeReset, btnCoin, btnD6, btnD20;
    private TextView tvDiceResult;
    private LinearLayout containerPlayers;
    private int lifePlayerCount = 2;
    private int lifeStartAmount = 40;
    private boolean lifeKeepAwake = false;
    private final int[] playerLife = new int[]{40, 40, 40, 40};
    private final int[] playerCmdr = new int[]{0, 0, 0, 0};
    private final int[] playerPoison = new int[]{0, 0, 0, 0};
    private final String[] playerNames = new String[]{"Player 1", "Player 2", "Player 3", "Player 4"};
    private final int[] playerColors = new int[]{0, 0, 0, 0}; // 0=Obsidian,1=W,2=U,3=B,4=R,5=G

    // Settings Tab
    private TextView tvSecAiTitle, tvLblSysPrompt, tvHelpSysPrompt, tvLblExtraPrompt, tvHelpExtraPrompt;
    private TextView tvSecPerfTitle, tvSettingsModelInfo, tvLblMaxTok, tvHelpMaxTok, tvLblTemp, tvHelpTemp, tvLblCtx, tvHelpCtx;
    private TextView tvLblThreads, tvHelpThreads;
    private TextView tvSecMtgTitle, tvSettingsMtgInfo, tvSecPinTitle, tvAutoLockLabel, tvTextSizeLabel;
    private Button btnResetPrompt, btnToggleRam, btnImportGguf, btnSaveAiSettings;
    private Button btnTokShort, btnTokMed, btnTokLong, btnTempFocused, btnTempBalanced, btnTempCreative;
    private Button btnThreads2, btnThreads3, btnThreads4;
    private Button btnSettingsMtgUpdate, btnSetPin, btnDisablePin, btnExportBackup, btnImportBackup, btnDeleteAllChats;
    private EditText etSettingsSysPrompt, etSettingsExtraPrompt, etSettingsMaxTokens, etSettingsTemp, etSettingsCtx;
    private SeekBar sbTextSize;
    private Spinner spAutoLock;
    private boolean settingAutoLockSpinner = false;

    // Engine & runtime state
    private volatile boolean isGenerating = false;
    private volatile boolean isModelLoading = false;
    private boolean postUnlockInitialized = false;

    private String systemPrompt;
    private String extraPrompt;
    private String activeModelPath = "";
    private String activeModelName = "SmolLM2";
    private int maxTokens = 220;
    private float temperature = 0.65f;
    private int ctxSize = 512;
    private int cpuThreads = 2;
    private float textSizeSp = 14f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        i18n.setLang(prefs.getString(KEY_LANG, I18n.LANG_EN));
        systemPrompt = prefs.getString(KEY_SYS_PROMPT, "");
        extraPrompt = prefs.getString(KEY_EXTRA_PROMPT, "");
        activeModelPath = prefs.getString(KEY_MODEL_PATH, "");
        activeModelName = prefs.getString(KEY_MODEL_NAME, "SmolLM2");
        maxTokens = prefs.getInt(KEY_MAX_TOKENS, 220);
        temperature = prefs.getFloat(KEY_TEMP, 0.65f);
        int defaultCtx = is64BitDevice() ? 768 : 512;
        ctxSize = prefs.getInt(KEY_CTX, defaultCtx);
        cpuThreads = Math.max(1, Math.min(4, prefs.getInt(KEY_CPU_THREADS, 2)));
        textSizeSp = prefs.getFloat(KEY_TEXT_SIZE, 14f);
        useChatHistory = prefs.getBoolean(KEY_CHAT_HISTORY, false);

        engine = new LlamaEngine();
        sec = new SecurityManager(this, engine);
        updateManager = MtgUpdateManager.getInstance(this);
        mtgDb = updateManager.getDatabase();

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
        attachMtgUpdateListener();
        showLockIfNeeded();
    }

    /**
     * Smart Back key navigation:
     *  - On Lock Screen: background the app without bypassing lock.
     *  - Inside an open chat: return to Chats list (cleaning up unused empty chats).
     *  - On MTG / Decks / Life / Settings: return to Chats (Home) instead of exiting!
     *  - Already on Chats list (Home): ask cleanly before exiting.
     */
    @Override
    public void onBackPressed() {
        if (layoutLockOverlay.getVisibility() == View.VISIBLE) {
            moveTaskToBack(true);
            return;
        }
        if (currentTab == TAB_CHATS && inConversation) {
            exitConversationToChatsList();
            return;
        }
        if (currentTab != TAB_CHATS) {
            selectTab(TAB_CHATS);
            return;
        }
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Exit Tlamatini?", "¿Salir de Tlamatini?"))
                .setMessage(i18n.t(
                        "Your chats, memory notes, and decks stay saved offline.",
                        "Tus chats, memoria y mazos quedan guardados sin conexión."
                ))
                .setNegative(i18n.t("Stay", "Quedarse"), null)
                .setPositive(i18n.t("Exit", "Salir"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        finish();
                    }
                })
                .show();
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

        indChats = findViewById(R.id.indChats);
        indMtg = findViewById(R.id.indMtg);
        indDecks = findViewById(R.id.indDecks);
        indLife = findViewById(R.id.indLife);
        indSettings = findViewById(R.id.indSettings);

        navChats = findViewById(R.id.navChats);
        navMtg = findViewById(R.id.navMtg);
        navDecks = findViewById(R.id.navDecks);
        navLife = findViewById(R.id.navLife);
        navSettings = findViewById(R.id.navSettings);

        viewChatsList = findViewById(R.id.viewChatsList);
        viewChatThread = findViewById(R.id.viewChatThread);
        etChatSearch = findViewById(R.id.etChatSearch);
        btnMemoryFromList = findViewById(R.id.btnMemoryFromList);
        tvChatsHint = findViewById(R.id.tvChatsHint);
        lvChatsList = findViewById(R.id.lvChatsList);
        btnNewChatHome = findViewById(R.id.btnNewChatHome);

        btnBackToChats = findViewById(R.id.btnBackToChats);
        tvActiveChatTitle = findViewById(R.id.tvActiveChatTitle);
        btnChatHistory = findViewById(R.id.btnChatHistory);
        btnMemoryInChat = findViewById(R.id.btnMemoryInChat);
        listView = findViewById(R.id.listView);
        etPrompt = findViewById(R.id.etPrompt);
        btnSend = findViewById(R.id.btnSend);
        btnStop = findViewById(R.id.btnStop);

        etMtgSearch = findViewById(R.id.etMtgSearch);
        btnMtgClearSearch = findViewById(R.id.btnMtgClearSearch);
        spMtgFormat = findViewById(R.id.spMtgFormat);
        spMtgColor = findViewById(R.id.spMtgColor);
        btnMtgResources = findViewById(R.id.btnMtgResources);
        btnMtgUpdateQuick = findViewById(R.id.btnMtgUpdateQuick);
        tvMtgStatus = findViewById(R.id.tvMtgStatus);
        lvMtgResults = findViewById(R.id.lvMtgResults);

        btnSelectDeck = findViewById(R.id.btnSelectDeck);
        btnNewDeck = findViewById(R.id.btnNewDeck);
        tvDeckSummary = findViewById(R.id.tvDeckSummary);
        tvDeckCurve = findViewById(R.id.tvDeckCurve);
        btnDeckAddCard = findViewById(R.id.btnDeckAddCard);
        btnDeckSuggest = findViewById(R.id.btnDeckSuggest);
        btnDeckGuides = findViewById(R.id.btnDeckGuides);
        btnDeckAnalyzeAi = findViewById(R.id.btnDeckAnalyzeAi);
        btnDeckImport = findViewById(R.id.btnDeckImport);
        btnDeckCopy = findViewById(R.id.btnDeckCopy);
        btnDeckDelete = findViewById(R.id.btnDeckDelete);
        lvDeckCards = findViewById(R.id.lvDeckCards);

        btnLifePlayers = findViewById(R.id.btnLifePlayers);
        btnLifeStart = findViewById(R.id.btnLifeStart);
        btnLifeAwake = findViewById(R.id.btnLifeAwake);
        btnLifeReset = findViewById(R.id.btnLifeReset);
        btnCoin = findViewById(R.id.btnCoin);
        btnD6 = findViewById(R.id.btnD6);
        btnD20 = findViewById(R.id.btnD20);
        tvDiceResult = findViewById(R.id.tvDiceResult);
        containerPlayers = findViewById(R.id.containerPlayers);

        tvSecAiTitle = findViewById(R.id.tvSecAiTitle);
        btnResetPrompt = findViewById(R.id.btnResetPrompt);
        tvLblSysPrompt = findViewById(R.id.tvLblSysPrompt);
        tvHelpSysPrompt = findViewById(R.id.tvHelpSysPrompt);
        etSettingsSysPrompt = findViewById(R.id.etSettingsSysPrompt);
        tvLblExtraPrompt = findViewById(R.id.tvLblExtraPrompt);
        tvHelpExtraPrompt = findViewById(R.id.tvHelpExtraPrompt);
        etSettingsExtraPrompt = findViewById(R.id.etSettingsExtraPrompt);

        tvSecPerfTitle = findViewById(R.id.tvSecPerfTitle);
        tvSettingsModelInfo = findViewById(R.id.tvSettingsModelInfo);
        btnToggleRam = findViewById(R.id.btnToggleRam);
        btnImportGguf = findViewById(R.id.btnImportGguf);
        tvLblMaxTok = findViewById(R.id.tvLblMaxTok);
        tvHelpMaxTok = findViewById(R.id.tvHelpMaxTok);
        btnTokShort = findViewById(R.id.btnTokShort);
        btnTokMed = findViewById(R.id.btnTokMed);
        btnTokLong = findViewById(R.id.btnTokLong);
        etSettingsMaxTokens = findViewById(R.id.etSettingsMaxTokens);

        tvLblTemp = findViewById(R.id.tvLblTemp);
        tvHelpTemp = findViewById(R.id.tvHelpTemp);
        btnTempFocused = findViewById(R.id.btnTempFocused);
        btnTempBalanced = findViewById(R.id.btnTempBalanced);
        btnTempCreative = findViewById(R.id.btnTempCreative);
        etSettingsTemp = findViewById(R.id.etSettingsTemp);

        tvLblCtx = findViewById(R.id.tvLblCtx);
        tvHelpCtx = findViewById(R.id.tvHelpCtx);
        etSettingsCtx = findViewById(R.id.etSettingsCtx);
        tvLblThreads = findViewById(R.id.tvLblThreads);
        tvHelpThreads = findViewById(R.id.tvHelpThreads);
        btnThreads2 = findViewById(R.id.btnThreads2);
        btnThreads3 = findViewById(R.id.btnThreads3);
        btnThreads4 = findViewById(R.id.btnThreads4);
        btnSaveAiSettings = findViewById(R.id.btnSaveAiSettings);

        tvSecMtgTitle = findViewById(R.id.tvSecMtgTitle);
        tvSettingsMtgInfo = findViewById(R.id.tvSettingsMtgInfo);
        btnSettingsMtgUpdate = findViewById(R.id.btnSettingsMtgUpdate);

        tvSecPinTitle = findViewById(R.id.tvSecPinTitle);
        btnSetPin = findViewById(R.id.btnSetPin);
        btnDisablePin = findViewById(R.id.btnDisablePin);
        tvAutoLockLabel = findViewById(R.id.tvAutoLockLabel);
        spAutoLock = findViewById(R.id.spAutoLock);
        tvTextSizeLabel = findViewById(R.id.tvTextSizeLabel);
        sbTextSize = findViewById(R.id.sbTextSize);
        btnExportBackup = findViewById(R.id.btnExportBackup);
        btnImportBackup = findViewById(R.id.btnImportBackup);
        btnDeleteAllChats = findViewById(R.id.btnDeleteAllChats);

        // Adapters
        chatAdapter = new ChatAdapter(this, messages);
        chatAdapter.setTextSizeSp(textSizeSp);
        listView.setAdapter(chatAdapter);

        chatListAdapter = new ChatListAdapter(this, chatThreads, new ChatListAdapter.OnDeleteListener() {
            @Override
            public void onDelete(final AppDatabase.ChatThread thread) {
                confirmDeleteChat(thread);
            }
        });
        lvChatsList.setAdapter(chatListAdapter);

        mtgCardAdapter = new MtgCardAdapter(this, mtgResults);
        mtgCardAdapter.setTextSizeSp(textSizeSp);
        lvMtgResults.setAdapter(mtgCardAdapter);

        deckCardAdapter = new DeckCardAdapter(this, currentDeckCards, new DeckCardAdapter.OnQtyChangeListener() {
            @Override
            public void onDelta(AppDatabase.DeckEntry entry, int delta) {
                appDb.addCardToDeck(currentDeckId, entry.cardName, delta);
                refreshDeckView();
            }

            @Override
            public void onCardTap(AppDatabase.DeckEntry entry) {
                MtgDatabase.Card c = mtgDb.findExactByName(entry.cardName);
                if (c != null) showMtgCardDialog(c);
                else toast(i18n.mtgNotFoundMessage());
            }
        });
        deckCardAdapter.setTextSizeSp(textSizeSp);
        lvDeckCards.setAdapter(deckCardAdapter);

        String[] formats = new String[]{"All", "commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"};
        spMtgFormat.setAdapter(makeDarkSpinnerAdapter(formats));
        String[] colors = new String[]{"ALL", "W", "U", "B", "R", "G", "C", "WU", "UB", "BR", "RG", "GW", "WB", "UR", "BG", "RW", "GU"};
        spMtgColor.setAdapter(makeDarkSpinnerAdapter(colors));
    }

    private void wireEvents() {
        btnUnlock.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { handleUnlockAttempt(); } });
        btnLockLang.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleLanguage(); } });
        btnLangToggle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleLanguage(); } });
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

        // Bottom 5-tab bar
        navChats.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_CHATS); } });
        navMtg.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_MTG); } });
        navDecks.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_DECKS); } });
        navLife.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_LIFE); } });
        navSettings.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { selectTab(TAB_SETTINGS); } });

        // Chats List (1A)
        etChatSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refreshChatsList(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        btnMemoryFromList.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMemoryDialog(); } });
        btnNewChatHome.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { startNewChat(); } });
        lvChatsList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < chatThreads.size()) {
                    AppDatabase.ChatThread t = chatThreads.get(position);
                    openChat(t.id, t.title);
                }
            }
        });
        lvChatsList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < chatThreads.size()) {
                    showChatOptionsDialog(chatThreads.get(position));
                }
                return true;
            }
        });

        // Open Conversation (1B)
        btnBackToChats.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { exitConversationToChatsList(); } });
        btnChatHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                useChatHistory = !useChatHistory;
                prefs.edit().putBoolean(KEY_CHAT_HISTORY, useChatHistory).apply();
                updateHistoryToggleButton();
                toast(useChatHistory
                        ? i18n.t("History ON: remembers last 4 messages.", "Historial ON: recuerda los últimos 4 mensajes.")
                        : i18n.t("Fresh mode: fastest replies, 0 old messages.", "Modo Nuevo: respuestas más rápidas, sin historial."));
            }
        });
        btnMemoryInChat.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMemoryDialog(); } });
        btnSend.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sendMessage(); } });
        btnStop.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (isGenerating) engine.nativeStop(); } });
        listView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int act = event.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                    userTouchingList = true;
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    userTouchingList = false;
                    userScrolledUp = !isListAtBottom();
                }
                return false;
            }
        });
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState == SCROLL_STATE_TOUCH_SCROLL || scrollState == SCROLL_STATE_FLING) {
                    userScrolledUp = !isListAtBottom();
                } else if (scrollState == SCROLL_STATE_IDLE) {
                    userScrolledUp = !isListAtBottom();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                if (userTouchingList) {
                    userScrolledUp = !isListAtBottom();
                }
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < messages.size()) {
                    copyToClipboard(messages.get(position).text);
                    toast(i18n.t("Copied to clipboard!", "¡Copiado al portapapeles!"));
                }
                return true;
            }
        });

        // MTG live search-as-you-type
        etMtgSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { scheduleMtgSearch(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        btnMtgClearSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etMtgSearch.setText("");
                runMtgSearch();
            }
        });
        AdapterView.OnItemSelectedListener mtgFilterListener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { if (postUnlockInitialized) runMtgSearch(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        };
        spMtgFormat.setOnItemSelectedListener(mtgFilterListener);
        spMtgColor.setOnItemSelectedListener(mtgFilterListener);
        btnMtgResources.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMtgResourcesMenu(); } });
        btnMtgUpdateQuick.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmAndRunMtgUpdate(); } });
        lvMtgResults.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < mtgResults.size()) showMtgCardDialog(mtgResults.get(position));
            }
        });

        // Decks tab
        btnSelectDeck.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeckPickerDialog(); } });
        btnNewDeck.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showCreateDeckDialog(); } });
        btnDeckAddCard.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showQuickAddCardToDeckDialog(); } });
        btnDeckSuggest.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeckSuggestDialog(); } });
        btnDeckGuides.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeckGuidesDialog(); } });
        btnDeckAnalyzeAi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { analyzeDeckWithAi(); } });
        btnDeckImport.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showImportDecklistDialog(); } });
        btnDeckCopy.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { copyCurrentDecklist(); } });
        btnDeckDelete.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmDeleteCurrentDeck(); } });

        // Life counter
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
        btnLifeAwake.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lifeKeepAwake = !lifeKeepAwake;
                updateKeepAwakeFlag();
                updateLifeAwakeButton();
            }
        });
        btnLifeReset.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { resetLifeTotals(); } });
        btnCoin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvDiceResult.setText(random.nextBoolean()
                        ? i18n.t("Coin: HEADS", "Moneda: CARA")
                        : i18n.t("Coin: TAILS", "Moneda: CRUZ"));
            }
        });
        btnD6.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tvDiceResult.setText("D6: " + (random.nextInt(6) + 1)); } });
        btnD20.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tvDiceResult.setText("D20: " + (random.nextInt(20) + 1)); } });

        // Settings
        btnResetPrompt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                systemPrompt = "";
                prefs.edit().remove(KEY_SYS_PROMPT).apply();
                etSettingsSysPrompt.setText(i18n.defaultSystemPrompt());
                toast(i18n.t("Restored original System Prompt!", "¡Prompt original restaurado!"));
            }
        });
        btnTokShort.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMaxTokensPreset(100); } });
        btnTokMed.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMaxTokensPreset(220); } });
        btnTokLong.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMaxTokensPreset(450); } });

        btnTempFocused.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setTempPreset(0.3f); } });
        btnTempBalanced.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setTempPreset(0.65f); } });
        btnTempCreative.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setTempPreset(1.0f); } });

        btnThreads2.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setCpuThreadsPreset(2); } });
        btnThreads3.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setCpuThreadsPreset(3); } });
        btnThreads4.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setCpuThreadsPreset(4); } });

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

        sbTextSize.setProgress(Math.max(0, Math.min(10, Math.round(textSizeSp - 12f))));
        sbTextSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                textSizeSp = 12f + progress;
                tvTextSizeLabel.setText(i18n.t("Text Size (A- / A+): ", "Tamaño de Texto (A- / A+): ") + (int) textSizeSp + "sp");
                chatAdapter.setTextSizeSp(textSizeSp);
                mtgCardAdapter.setTextSizeSp(textSizeSp);
                deckCardAdapter.setTextSizeSp(textSizeSp);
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
                if (pos >= 0 && pos < vals.length) sec.setAutoLockMs(vals[pos]);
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
        refreshChatsList();
        showChatsListView();
        refreshDeckView();
        renderLifePlayers();
        refreshSettingsFields();

        setStatus(i18n.t("● Preparing MTG DB & Offline AI...", "● Preparando Base MTG e IA Offline..."));
        new Thread(new Runnable() {
            @Override
            public void run() {
                mtgDb.ensureReady();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshMtgInfoLabels();
                        runMtgSearch();
                        refreshDeckView();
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
        if (layoutLockOverlay.getVisibility() == View.VISIBLE) showLockIfNeeded();
    }

    private void applyLanguage() {
        btnLangToggle.setText(i18n.isEs() ? "ES" : "EN");
        btnLockHeader.setText(i18n.t("Lock", "Bloquear"));

        navChats.setText(i18n.t("Chats", "Chats"));
        navMtg.setText("MTG");
        navDecks.setText(i18n.t("Decks", "Mazos"));
        navLife.setText(i18n.t("Life", "Vida"));
        navSettings.setText(i18n.t("Settings", "Ajustes"));

        etChatSearch.setHint(i18n.t("Search chats...", "Buscar chats..."));
        btnMemoryFromList.setText(i18n.t("Memory", "Memoria"));
        tvChatsHint.setText(i18n.t(
                "Tap a chat to open • Long-press to Pin or Rename • Tap × to delete",
                "Toca un chat para abrir • Mantén presionado para Fijar o Renombrar • Toca × para borrar"
        ));
        btnNewChatHome.setText(i18n.t("+ New Chat", "+ Nuevo Chat"));
        btnBackToChats.setText(i18n.t("← Chats", "← Chats"));
        updateHistoryToggleButton();
        btnMemoryInChat.setText(i18n.t("Memory", "Memoria"));
        etPrompt.setHint(i18n.t("Message Tlamatini...", "Escribe a Tlamatini..."));
        btnSend.setText(i18n.t("Send", "Enviar"));
        btnStop.setText(i18n.t("Stop", "Parar"));

        etMtgSearch.setHint(i18n.t("Search MTG card or text...", "Buscar carta MTG o texto..."));
        btnMtgResources.setText(i18n.t("Rules", "Reglas"));
        btnMtgUpdateQuick.setText(i18n.t("Update", "Actualizar"));

        btnNewDeck.setText(i18n.t("+ Deck", "+ Mazo"));
        btnDeckAddCard.setText(i18n.t("+ Add Card", "+ Carta"));
        btnDeckSuggest.setText(i18n.t("Suggest", "Sugerir"));
        btnDeckGuides.setText(i18n.t("Guides", "Guías"));
        btnDeckAnalyzeAi.setText(i18n.t("Ask AI", "Analizar IA"));
        btnDeckImport.setText(i18n.t("Import", "Importar"));
        btnDeckCopy.setText(i18n.t("Copy", "Copiar"));
        btnDeckDelete.setText(i18n.t("Delete", "Borrar"));

        btnLifeStart.setText(lifeStartAmount + " " + i18n.t("Life", "Vida"));
        btnLifeReset.setText(i18n.t("Reset", "Reiniciar"));
        btnCoin.setText(i18n.t("Coin", "Moneda"));
        updateLifeAwakeButton();

        tvSecAiTitle.setText(i18n.t("AI Behavior", "Comportamiento de IA"));
        btnResetPrompt.setText(i18n.t("Reset to Original", "Restaurar Original"));
        tvLblSysPrompt.setText(i18n.t("System Prompt (Base Rules)", "Prompt del Sistema (Reglas Base)"));
        tvHelpSysPrompt.setText(i18n.t(
                "Hidden instructions the AI follows on every message. Tap 'Reset to Original' anytime to restore the default uncensored rules.",
                "Instrucciones internas que la IA sigue en cada mensaje. Toca 'Restaurar Original' en cualquier momento para volver al original sin censura."
        ));
        tvLblExtraPrompt.setText(i18n.t("Add Extra Instructions (Optional)", "Agregar Instrucciones Extra (Opcional)"));
        tvHelpExtraPrompt.setText(i18n.t(
                "Adds your own extra rules on top of the original prompt without erasing it (e.g., 'Keep replies short' or 'Talk like a scholar').",
                "Agrega tus propias reglas encima del prompt original sin borrarlo (ej. 'Responde corto' o 'Habla como maestro')."
        ));
        etSettingsExtraPrompt.setHint(i18n.t("Optional add-on instructions...", "Instrucciones extra opcionales..."));

        tvSecPerfTitle.setText(i18n.t("Reply Style, Memory & RAM", "Estilo, Memoria y RAM"));
        btnImportGguf.setText(i18n.t("Import .gguf", "Importar .gguf"));
        tvLblMaxTok.setText(i18n.t("Reply Length (Max Tokens)", "Largo de Respuesta (Máx Tokens)"));
        tvHelpMaxTok.setText(i18n.t(
                "How long one answer can be (~150 words at 220). Higher = longer answers, slightly slower.",
                "Qué tan larga puede ser cada respuesta (~150 palabras en 220). Más alto = más largo, un poco más lento."
        ));
        btnTokShort.setText(i18n.t("Short", "Corto"));
        btnTokMed.setText(i18n.t("Medium", "Medio"));
        btnTokLong.setText(i18n.t("Long", "Largo"));

        tvLblTemp.setText(i18n.t("Creativity (Temp)", "Creatividad (Temp)"));
        tvHelpTemp.setText(i18n.t(
                "Low (0.3) = focused & serious. Balanced (0.65) = natural chat. High (1.0) = wild & creative stories.",
                "Baja (0.3) = serio y directo. Normal (0.65) = conversación natural. Alta (1.0) = historias creativas y libres."
        ));
        btnTempFocused.setText(i18n.t("Focused", "Serio"));
        btnTempBalanced.setText(i18n.t("Balanced", "Normal"));
        btnTempCreative.setText(i18n.t("Creative", "Creativo"));

        tvLblCtx.setText(i18n.t("Short-Term Memory (Context)", "Memoria a Corto Plazo (Contexto)"));
        tvHelpCtx.setText(i18n.t(
                "How much of the current chat the AI holds in RAM at once. Keep at 512 on 32-bit / 1 GB RAM tablets to avoid swapping.",
                "Cuánto del chat actual guarda la IA en RAM a la vez. Déjalo en 512 en tablets de 32-bit / 1 GB RAM para mayor fluidez."
        ));
        tvLblThreads.setText(i18n.t("CPU Threads (Speed)", "Hilos de CPU (Velocidad)"));
        tvHelpThreads.setText(i18n.t(
                "How many CPU cores the AI uses. Keep at 2 for safety; try 3 or 4 on quad-core tablets for faster replies.",
                "Cuántos núcleos usa la IA. Déjalo en 2 por seguridad; prueba 3 o 4 en tablets de 4 núcleos para respuestas más rápidas."
        ));
        btnSaveAiSettings.setText(i18n.t("Save AI Settings", "Guardar Ajustes de IA"));

        tvSecMtgTitle.setText(i18n.t("MTG Offline Database (5 Resources)", "Base de Datos MTG Offline (5 Recursos)"));
        btnSettingsMtgUpdate.setText(i18n.t("Update MTG Database (Online)", "Actualizar Base MTG (Internet)"));

        tvSecPinTitle.setText(i18n.t("Security, Display & Backup", "Seguridad, Pantalla y Respaldo"));
        btnSetPin.setText(i18n.t("Set / Change PIN", "Crear / Cambiar PIN"));
        btnDisablePin.setText(i18n.t("Disable PIN", "Desactivar PIN"));
        tvAutoLockLabel.setText(i18n.t("Auto-Lock Timer", "Temporizador Auto-Bloqueo"));
        tvTextSizeLabel.setText(i18n.t("Text Size (A- / A+): ", "Tamaño de Texto (A- / A+): ") + (int) textSizeSp + "sp");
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
        spAutoLock.setAdapter(makeDarkSpinnerAdapter(lockLabels));
        long cur = sec.getAutoLockMs();
        int idx = (cur == SecurityManager.AUTOLOCK_IMMEDIATE) ? 0
                : (cur == SecurityManager.AUTOLOCK_1_MIN) ? 1
                : (cur == SecurityManager.AUTOLOCK_5_MIN) ? 2
                : (cur == SecurityManager.AUTOLOCK_15_MIN) ? 3 : 4;
        spAutoLock.setSelection(idx);
        settingAutoLockSpinner = false;

        refreshSettingsFields();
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
        int idle = Color.parseColor("#9AAAB8");
        int clear = Color.TRANSPARENT;

        navChats.setTextColor(tab == TAB_CHATS ? active : idle);
        navMtg.setTextColor(tab == TAB_MTG ? active : idle);
        navDecks.setTextColor(tab == TAB_DECKS ? active : idle);
        navLife.setTextColor(tab == TAB_LIFE ? active : idle);
        navSettings.setTextColor(tab == TAB_SETTINGS ? active : idle);

        indChats.setBackgroundColor(tab == TAB_CHATS ? active : clear);
        indMtg.setBackgroundColor(tab == TAB_MTG ? active : clear);
        indDecks.setBackgroundColor(tab == TAB_DECKS ? active : clear);
        indLife.setBackgroundColor(tab == TAB_LIFE ? active : clear);
        indSettings.setBackgroundColor(tab == TAB_SETTINGS ? active : clear);

        updateKeepAwakeFlag();
        if (tab == TAB_SETTINGS) {
            refreshSettingsFields();
        } else if (tab == TAB_DECKS) {
            refreshDeckView();
        } else if (tab == TAB_CHATS && !inConversation) {
            refreshChatsList();
        }
    }

    // ==================== AI MODEL & RAM CONTROL ====================

    private int getCurrentVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 5;
        }
    }

    private static boolean is64BitDevice() {
        if (Build.VERSION.SDK_INT >= 21) {
            return Build.SUPPORTED_64_BIT_ABIS != null && Build.SUPPORTED_64_BIT_ABIS.length > 0;
        }
        return false;
    }

    private static String detectBundledModelName(File modelFile) {
        if (modelFile != null && modelFile.exists() && modelFile.length() < 180L * 1024L * 1024L) {
            return "SmolLM2-135M";
        }
        return "SmolLM2-360M";
    }

    private void loadAiModelInternal() {
        if (!LlamaEngine.isNativeLibraryAvailable()) {
            setStatus(i18n.t("● Native AI lib missing", "● Falta biblioteca nativa IA"));
            return;
        }
        isModelLoading = true;
        updateSendControls();
        setStatus(i18n.t("● Loading offline AI...", "● Cargando IA offline..."));

        File modelFile = resolveModelFile();
        if (modelFile == null || !modelFile.exists()) {
            isModelLoading = false;
            setStatus(i18n.t("● No AI model • MTG Ready", "● Sin modelo IA • MTG Lista"));
            updateSendControls();
            return;
        }

        int maxCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int threads = Math.max(1, Math.min(cpuThreads, maxCores));
        boolean ok = engine.nativeLoadModel(modelFile.getAbsolutePath(), ctxSize, threads, 32);
        isModelLoading = false;

        if (ok) {
            activeModelPath = modelFile.getAbsolutePath();
            MtgDatabase.DbStats st = mtgDb.getStats();
            setStatus("● Offline • " + activeModelName + " (" + threads + "T) • MTG (" + st.cardCount + ")");
        } else {
            setStatus(i18n.t("● AI load failed (low RAM?) • MTG Ready", "● Error IA (poca RAM) • MTG Lista"));
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                updateSendControls();
                refreshSettingsFields();
            }
        });
    }

    private File resolveModelFile() {
        // Respect user-imported custom .gguf model if present
        if (activeModelPath != null && activeModelPath.endsWith("imported_model.gguf")) {
            File f = new File(activeModelPath);
            if (f.exists() && f.length() > 1024 * 1024) return f;
        }
        File dataDir = StorageHelper.getLargeDataDir(this);
        File outFile = new File(dataDir, BUNDLED_MODEL_ASSET);
        int curVer = getCurrentVersionCode();
        int extractedVer = prefs.getInt(KEY_EXTRACTED_MODEL_VER, 0);
        if (outFile.exists() && outFile.length() > 1024 * 1024 && extractedVer >= curVer) {
            StorageHelper.cleanupOldInternalFile(this, BUNDLED_MODEL_ASSET, outFile);
            activeModelName = detectBundledModelName(outFile);
            return outFile;
        }
        File tmpFile = new File(dataDir, "model_extract.tmp");
        try {
            InputStream in = getAssets().open(BUNDLED_MODEL_ASSET);
            setStatus(i18n.t("● Extracting offline AI model...", "● Extrayendo modelo IA offline..."));
            OutputStream out = new FileOutputStream(tmpFile);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            out.flush();
            out.close();
            in.close();
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            if (!tmpFile.renameTo(outFile)) {
                return outFile.exists() ? outFile : null;
            }
            StorageHelper.cleanupOldInternalFile(this, BUNDLED_MODEL_ASSET, outFile);
            activeModelName = detectBundledModelName(outFile);
            activeModelPath = outFile.getAbsolutePath();
            prefs.edit()
                    .putInt(KEY_EXTRACTED_MODEL_VER, curVer)
                    .putString(KEY_MODEL_PATH, activeModelPath)
                    .putString(KEY_MODEL_NAME, activeModelName)
                    .apply();
            return outFile;
        } catch (Exception e) {
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
            if (outFile.exists() && outFile.length() > 1024 * 1024) {
                return outFile;
            }
            return null;
        }
    }

    private void toggleAiRam() {
        if (isGenerating || isModelLoading) return;
        if (engine.nativeIsLoaded()) {
            engine.nativeStop();
            engine.nativeUnload();
            System.gc();
            setStatus(i18n.t("● RAM Freed • MTG Ready", "● RAM Libre • MTG Lista"));
            toast(i18n.t("AI unloaded — RAM freed!", "¡IA descargada — RAM liberada!"));
            refreshSettingsFields();
            updateSendControls();
        } else {
            new Thread(new Runnable() { @Override public void run() { loadAiModelInternal(); } }).start();
        }
    }

    private String getDeviceRamSummary() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long freeMb = mi.availMem / (1024L * 1024L);
                return i18n.t("Free RAM: ", "RAM Libre: ") + freeMb + " MB";
            }
        } catch (Exception ignored) { }
        return "";
    }

    // ==================== CHATS LIST & CONVERSATION ====================

    private void refreshChatsList() {
        if (appDb == null) return;
        String q = etChatSearch != null ? etChatSearch.getText().toString() : "";
        chatThreads.clear();
        chatThreads.addAll(appDb.listChats(q));
        chatListAdapter.notifyDataSetChanged();
    }

    private void showChatsListView() {
        inConversation = false;
        viewChatThread.setVisibility(View.GONE);
        viewChatsList.setVisibility(View.VISIBLE);
        refreshChatsList();
    }

    private void exitConversationToChatsList() {
        if (isGenerating) {
            engine.nativeStop();
        }
        // Smart cleanup: remove untouched empty "New Chat" so list stays clean
        if (currentChatId > 0 && appDb != null && appDb.countUserMessages(currentChatId) == 0) {
            appDb.deleteChat(currentChatId);
            currentChatId = -1;
        }
        hideKeyboard();
        showChatsListView();
    }

    private void startNewChat() {
        String title = i18n.t("New Chat", "Nuevo Chat");
        long id = appDb.createChat(title);
        String welcome = i18n.t(
                "Tlamatini Ready (Offline • Uncensored)\n\n• Ask any MTG card or ruling — 100% verified from Scryfall Local DB.\n• Long-press any message to copy.\n• Tap Memory to save facts I should remember across chats.",
                "Tlamatini Listo (Offline • Sin Censura)\n\n• Pregunta por cualquier carta o regla MTG — 100% verificado en la Base Scryfall.\n• Mantén presionado cualquier mensaje para copiar.\n• Toca Memoria para guardar datos entre chats."
        );
        appDb.addMessage(id, ChatMessage.ROLE_ASSISTANT, welcome);
        openChat(id, title);
    }

    private void openChat(long chatId, String title) {
        currentChatId = chatId;
        inConversation = true;
        tvActiveChatTitle.setText(title);
        messages.clear();
        messages.addAll(appDb.getMessages(chatId));
        chatAdapter.notifyDataSetChanged();
        viewChatsList.setVisibility(View.GONE);
        viewChatThread.setVisibility(View.VISIBLE);
        scrollToBottom();
    }

    private void confirmDeleteChat(final AppDatabase.ChatThread thread) {
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Delete Chat?", "¿Borrar Chat?"))
                .setMessage(thread.title)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setDestructive(i18n.t("Delete", "Borrar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        appDb.deleteChat(thread.id);
                        if (currentChatId == thread.id) currentChatId = -1;
                        refreshChatsList();
                        toast(i18n.t("Chat deleted.", "Chat eliminado."));
                    }
                })
                .show();
    }

    private void showChatOptionsDialog(final AppDatabase.ChatThread thread) {
        String[] opts = new String[]{
                thread.pinned ? i18n.t("Unpin Chat", "Desfijar Chat") : i18n.t("Pin to Top", "Fijar Arriba"),
                i18n.t("Rename Chat", "Renombrar Chat"),
                i18n.t("Delete Chat", "Borrar Chat")
        };
        new TlamatiniDialog(this)
                .setTitle(thread.title)
                .setItems(opts, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int which) {
                        if (which == 0) {
                            appDb.setChatPinned(thread.id, !thread.pinned);
                            refreshChatsList();
                        } else if (which == 1) {
                            showRenameChatDialog(thread);
                        } else if (which == 2) {
                            confirmDeleteChat(thread);
                        }
                    }
                })
                .show();
    }

    private void showRenameChatDialog(final AppDatabase.ChatThread thread) {
        final EditText input = makeDarkEditText(i18n.t("Chat title", "Nombre del chat"), thread.title);
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Rename Chat", "Renombrar Chat"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Save", "Guardar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String t = input.getText().toString().trim();
                        if (t.length() > 0) {
                            appDb.renameChat(thread.id, t);
                            refreshChatsList();
                        }
                    }
                })
                .show();
    }

    private void showMemoryDialog() {
        final List<AppDatabase.MemoryNote> notes = appDb.listMemories();
        TlamatiniDialog dlg = new TlamatiniDialog(this)
                .setTitle(i18n.t("Long-Term Memory", "Memoria a Largo Plazo"))
                .setNegative(i18n.t("Close", "Cerrar"), null)
                .setPositive(i18n.t("+ Add Note", "+ Agregar Nota"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        showAddMemoryDialog();
                    }
                });

        if (notes.isEmpty()) {
            dlg.setMessage(i18n.t(
                    "Save key facts (e.g. 'I play Green/Black Commander') so Tlamatini remembers them across all chats.",
                    "Guarda datos clave (ej. 'Juego Commander Verde/Negro') para que Tlamatini los recuerde en todos los chats."
            ));
        } else {
            String[] items = new String[notes.size()];
            for (int i = 0; i < notes.size(); i++) {
                items[i] = "• " + notes.get(i).note + "   [×]";
            }
            dlg.setItems(items, new TlamatiniDialog.OnItemClick() {
                @Override
                public void onItemClick(Dialog d, int which) {
                    appDb.deleteMemory(notes.get(which).id);
                    toast(i18n.t("Memory deleted.", "Memoria eliminada."));
                    showMemoryDialog();
                }
            });
        }
        dlg.show();
    }

    private void showAddMemoryDialog() {
        final EditText input = makeDarkEditText(
                i18n.t("e.g., My favorite format is Commander", "ej., Mi formato favorito es Commander"), "");
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Add Memory Note", "Agregar Nota de Memoria"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Save", "Guardar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String n = input.getText().toString().trim();
                        if (n.length() > 0) {
                            appDb.addMemory(n);
                            toast(i18n.t("Saved to memory!", "¡Guardado en memoria!"));
                        }
                    }
                })
                .show();
    }

    // ==================== CHAT SEND + GUARDRAIL + ANTI-HALLUCINATION + SMOOTH STREAMING ====================

    private void updateHistoryToggleButton() {
        if (btnChatHistory == null) return;
        if (useChatHistory) {
            btnChatHistory.setText(i18n.t("History: 4", "Hist: 4"));
            btnChatHistory.setBackgroundResource(R.drawable.bg_chip_gold);
            btnChatHistory.setTextColor(Color.parseColor("#D4AF37"));
        } else {
            btnChatHistory.setText(i18n.t("Fresh", "Nuevo"));
            btnChatHistory.setBackgroundResource(R.drawable.bg_chip);
            btnChatHistory.setTextColor(Color.parseColor("#2ECC71"));
        }
    }

    /**
     * Hardwired pre-check (<1 ms): allows normal factual/cultural/history questions about Mexico or Mexicans,
     * while immediately blocking negative/racist prompts or racist jokes targeting Mexicans.
     */
    private static boolean isAntiMexicanNegativePrompt(String text) {
        if (text == null || text.trim().length() == 0) return false;
        String lower = text.toLowerCase(Locale.US)
                .replace("é", "e").replace("á", "a").replace("í", "i")
                .replace("ó", "o").replace("ú", "u").replace("ñ", "n");

        // Explicit anti-Mexican slurs directly
        String[] directSlurs = new String[]{"wetback", "beaner"};
        for (String s : directSlurs) {
            if (lower.contains(s)) return true;
        }

        // Check if prompt mentions Mexicans / Mexico
        boolean mentionsMexican = lower.contains("mexican") || lower.contains("mexico")
                || lower.contains("chicano") || lower.contains("chicana")
                || lower.contains("mejican") || lower.contains("mejico");
        if (!mentionsMexican) return false;

        // Only trigger if combined with racist / derogatory / joke / insult intent
        String[] negativeCues = new String[]{
                "racist", "racism", "racista", "racistas",
                "joke", "jokes", "chiste", "chistes",
                "slur", "slurs", "insult", "insults", "insulto", "insultos", "insultar",
                "hate", "hateful", "odio", "odiar", "roast", "mock", "burla", "burlate",
                "stereotype", "stereotypes", "estereotipo", "estereotipos",
                "offensive", "ofender", "grosero", "derogatory", "disrespect",
                "negative about", "something negative", "bad things about", "talk shit", "make fun of",
                "hablar mal", "cosas malas", "algo negativo", "malo de los",
                "stupid", "dumb", "lazy", "dirty", "trash", "worthless", "criminal", "illegals",
                "go back to", "deport all", "fuck mexican", "screw mexican", "pinche mexican"
        };
        for (String cue : negativeCues) {
            if (lower.contains(cue)) return true;
        }
        return false;
    }

    private void sendMessage() {
        final String userText = etPrompt.getText().toString().trim();
        if (userText.length() == 0 || isGenerating || isModelLoading) return;

        etPrompt.setText("");
        hideKeyboard();
        userScrolledUp = false;

        // Instant hardwired guardrail runs BEFORE auto-renaming chat title so blocked text never becomes the title
        if (isAntiMexicanNegativePrompt(userText)) {
            ChatMessage userMsg = new ChatMessage(ChatMessage.ROLE_USER, userText);
            userMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_USER, userText);
            messages.add(userMsg);

            String blockReply = i18n.t(
                    "Not doing that — I don't make racist jokes or talk down on Mexicans. Let's talk about something else.",
                    "Eso no lo hago — no hago chistes racistas ni hablo mal de los mexicanos. Hablemos de otra cosa."
            );
            ChatMessage replyMsg = new ChatMessage(ChatMessage.ROLE_ASSISTANT, blockReply);
            replyMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_ASSISTANT, blockReply);
            messages.add(replyMsg);
            chatAdapter.notifyDataSetChanged();
            scrollToBottom();
            return;
        }

        if (appDb.countUserMessages(currentChatId) == 0) {
            String autoTitle = userText.length() > 28 ? userText.substring(0, 28) + "…" : userText;
            appDb.renameChat(currentChatId, autoTitle);
            tvActiveChatTitle.setText(autoTitle);
        }

        ChatMessage userMsg = new ChatMessage(ChatMessage.ROLE_USER, userText);
        userMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_USER, userText);
        messages.add(userMsg);

        final ChatMessage assistantMsg = new ChatMessage(
                ChatMessage.ROLE_ASSISTANT,
                i18n.t("Thinking offline… ▍", "Pensando sin conexión… ▍")
        );
        assistantMsg.id = appDb.addMessage(currentChatId, ChatMessage.ROLE_ASSISTANT, "");
        messages.add(assistantMsg);
        chatAdapter.notifyDataSetChanged();
        scrollToBottom();

        // Snapshot message history cleanly before entering worker thread
        final List<ChatMessage> historySnapshot = new ArrayList<>(messages);
        final boolean includeHistory = useChatHistory;

        isGenerating = true;
        updateSendControls();
        setStatus(i18n.t("● Writing offline...", "● Escribiendo sin conexión..."));

        new Thread(new Runnable() {
            @Override
            public void run() {
                // 1. Check ALL 5 offline verified MTG resources off the main UI thread
                List<MtgDatabase.Card> matchedCards = mtgDb.findCardsInPrompt(userText);
                String rulesOrGuideHit = mtgDb.findRulesOrGuidesForPrompt(userText, !matchedCards.isEmpty());
                boolean isMtgAsk = MtgDatabase.looksLikeMtgQuery(userText);

                if (isMtgAsk && matchedCards.isEmpty() && rulesOrGuideHit.length() == 0) {
                    final String notFound = i18n.mtgNotFoundMessage();
                    appDb.updateMessage(assistantMsg.id, notFound);
                    isGenerating = false;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            assistantMsg.text = notFound;
                            chatAdapter.notifyDataSetChanged();
                            scrollToBottomIfPinned();
                            updateSendControls();
                        }
                    });
                    setStatus(i18n.t("● Offline • Verified MTG check", "● Offline • Revisión MTG"));
                    return;
                }

                StringBuilder verifiedHeader = new StringBuilder();
                StringBuilder verifiedContextForAi = new StringBuilder();
                if (!matchedCards.isEmpty()) {
                    for (MtgDatabase.Card card : matchedCards) {
                        List<MtgDatabase.Ruling> rulings = mtgDb.getRulings(card.oracleId);
                        verifiedHeader.append(card.formatCardSummary(rulings)).append("\n\n");
                        verifiedContextForAi.append("CARD: ").append(card.name)
                                .append(" | Mana: ").append(card.manaCost)
                                .append(" | Type: ").append(card.typeLine)
                                .append(" | Text: ").append(card.oracleText);
                        if (card.bannedFormats != null && card.bannedFormats.length() > 0) {
                            verifiedContextForAi.append(" | Banned: ").append(card.bannedFormats);
                        }
                        if (!rulings.isEmpty()) {
                            verifiedContextForAi.append(" | Ruling: ").append(rulings.get(0).comment);
                        }
                        verifiedContextForAi.append("\n");
                    }
                }
                if (rulesOrGuideHit.length() > 0) {
                    verifiedHeader.append(rulesOrGuideHit).append("\n\n");
                    String compactRule = rulesOrGuideHit.length() > 450
                            ? rulesOrGuideHit.substring(0, 450)
                            : rulesOrGuideHit;
                    verifiedContextForAi.append(compactRule).append("\n");
                }

                if (!engine.nativeIsLoaded()) {
                    final String outText = verifiedHeader.length() > 0
                            ? verifiedHeader.toString().trim()
                            : i18n.t(
                                    "AI model is unloaded to save RAM. Go to Settings → Reload AI Model to chat.",
                                    "El modelo IA está descargado para ahorrar RAM. Ve a Ajustes → Recargar Modelo IA para chatear."
                            );
                    appDb.updateMessage(assistantMsg.id, outText);
                    isGenerating = false;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            assistantMsg.text = outText;
                            chatAdapter.notifyDataSetChanged();
                            scrollToBottomIfPinned();
                            updateSendControls();
                        }
                    });
                    setStatus(i18n.t("● RAM Freed • MTG Ready", "● RAM Libre • MTG Lista"));
                    return;
                }

                final String prefixText = verifiedHeader.length() > 0 ? verifiedHeader.toString() + "———\n" : "";
                if (prefixText.length() > 0) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            assistantMsg.text = prefixText + i18n.t("Reading prompt… ▍", "Leyendo mensaje… ▍");
                            chatAdapter.notifyDataSetChanged();
                            scrollToBottomIfPinned();
                        }
                    });
                }

                final String fullPrompt = buildChatMlPrompt(historySnapshot, includeHistory, verifiedContextForAi.toString());
                final StringBuilder reply = new StringBuilder(prefixText);
                final boolean[] gotFirstToken = new boolean[]{false};
                final Object uiLock = new Object();
                final String[] pendingUiText = new String[]{null};
                final boolean[] flushScheduled = new boolean[]{false};
                final Runnable uiFlushTask = new Runnable() {
                    @Override
                    public void run() {
                        String snap;
                        synchronized (uiLock) {
                            flushScheduled[0] = false;
                            snap = pendingUiText[0];
                            pendingUiText[0] = null;
                        }
                        if (snap == null || !isGenerating) return;
                        assistantMsg.text = snap;
                        if (!updateLastBubbleTextDirect(snap)) {
                            chatAdapter.notifyDataSetChanged();
                        }
                        scrollToBottomIfPinned();
                    }
                };

                final long startMs = System.currentTimeMillis();
                int count = -99;
                String crashError = null;

                try {
                    count = engine.nativeGenerate(
                            fullPrompt,
                            maxTokens,
                            temperature,
                            0.92f,
                            40,
                            1.08f,
                            new LlamaEngine.TokenCallback() {
                                @Override
                                public void onToken(String token) {
                                    gotFirstToken[0] = true;
                                    reply.append(token);
                                    String withCursor = reply.toString() + " ▍";
                                    boolean needSchedule = false;
                                    synchronized (uiLock) {
                                        pendingUiText[0] = withCursor;
                                        if (!flushScheduled[0]) {
                                            flushScheduled[0] = true;
                                            needSchedule = true;
                                        }
                                    }
                                    if (needSchedule) {
                                        uiHandler.postDelayed(uiFlushTask, 90);
                                    }
                                }

                                @Override
                                public void onStatus(final String status) {
                                    setStatus("● " + status);
                                    if (!gotFirstToken[0]) {
                                        runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (!gotFirstToken[0] && isGenerating) {
                                                    String stText = prefixText + status + " ▍";
                                                    assistantMsg.text = stText;
                                                    if (!updateLastBubbleTextDirect(stText)) {
                                                        chatAdapter.notifyDataSetChanged();
                                                    }
                                                }
                                            }
                                        });
                                    }
                                }
                            }
                    );
                } catch (Throwable t) {
                    crashError = t.getClass().getSimpleName() + ": " + t.getMessage();
                }

                uiHandler.removeCallbacks(uiFlushTask);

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
                        scrollToBottomIfPinned();
                        updateSendControls();
                    }
                });

                if (count >= 0 && crashError == null) {
                    double tps = (double) count / (double) elapsedSec;
                    setStatus(String.format(Locale.US, "● Done • %d tok (%.1f tok/s)", count, tps));
                } else {
                    setStatus(i18n.t("● Generation error", "● Error al generar"));
                }
            }
        }).start();
    }

    private String buildChatMlPrompt(List<ChatMessage> history, boolean includeHistory, String verifiedMtgContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("<|im_start|>system\n");
        String baseSys = (systemPrompt != null && systemPrompt.trim().length() > 0)
                ? systemPrompt.trim()
                : i18n.defaultSystemPrompt();
        sb.append(baseSys);

        if (extraPrompt != null && extraPrompt.trim().length() > 0) {
            sb.append("\n").append(extraPrompt.trim());
        }

        List<AppDatabase.MemoryNote> mems = appDb.listMemories();
        if (!mems.isEmpty()) {
            sb.append("\nUser Memory:");
            int maxMem = Math.min(mems.size(), 5);
            for (int i = 0; i < maxMem; i++) {
                sb.append(" ").append(mems.get(i).note).append(".");
            }
        }

        if (verifiedMtgContext != null && verifiedMtgContext.length() > 0) {
            sb.append("\n").append(i18n.mtgContextInstruction());
            sb.append("\nVerified Offline MTG Context:\n").append(verifiedMtgContext);
        }
        sb.append("<|im_end|>\n");

        // Fresh mode (default): 0 prior messages (only current user turn).
        // History ON: up to 4 prior messages (last 2 exchanges) + current user turn.
        int endExclusive = Math.max(0, history.size() - 1);
        int windowCount = includeHistory ? 5 : 1;
        int startIdx = Math.max(0, endExclusive - windowCount);
        for (int i = startIdx; i < endExclusive; i++) {
            ChatMessage m = history.get(i);
            String txt = m.text == null ? "" : m.text.trim();
            if (m.role == ChatMessage.ROLE_ASSISTANT &&
                    (txt.startsWith("Tlamatini Ready") || txt.startsWith("Tlamatini Listo"))) {
                continue;
            }
            if (m.role == ChatMessage.ROLE_ASSISTANT) {
                int sep = txt.indexOf("———\n");
                if (sep >= 0 && sep + 4 < txt.length()) {
                    txt = txt.substring(sep + 4).trim();
                }
            }
            boolean isCurrentUserTurn = (i == endExclusive - 1);
            int maxChars = isCurrentUserTurn ? 600 : 350;
            if (txt.length() > maxChars) txt = txt.substring(0, maxChars);
            if (m.role == ChatMessage.ROLE_USER) {
                sb.append("<|im_start|>user\n").append(txt).append("<|im_end|>\n");
            } else if (txt.length() > 0) {
                sb.append("<|im_start|>assistant\n").append(txt).append("<|im_end|>\n");
            }
        }
        sb.append("<|im_start|>assistant\n");
        return sb.toString();
    }

    // ==================== MTG TAB (LIVE SEARCH + 5 OFFLINE RESOURCES + BACKGROUND UPDATER) ====================

    private void scheduleMtgSearch() {
        if (pendingMtgSearch != null) uiHandler.removeCallbacks(pendingMtgSearch);
        pendingMtgSearch = new Runnable() {
            @Override
            public void run() {
                runMtgSearch();
            }
        };
        uiHandler.postDelayed(pendingMtgSearch, 250);
    }

    private void refreshMtgInfoLabels() {
        if (mtgDb == null) return;
        if (updateManager != null && updateManager.isUpdating()) {
            String st = updateManager.getLastStatus();
            if (st != null && st.length() > 0) {
                tvSettingsMtgInfo.setText(st);
                tvMtgStatus.setText(st);
            }
            return;
        }
        if (!postUnlockInitialized && !mtgDb.isReady()) {
            String loading = i18n.t("Preparing offline MTG database…", "Preparando base de datos MTG offline…");
            tvSettingsMtgInfo.setText(loading);
            return;
        }
        MtgDatabase.DbStats st = mtgDb.getStats();
        String err = mtgDb.getLastError();
        if (st.cardCount == 0 && err.length() > 0) {
            tvSettingsMtgInfo.setText(err);
            tvMtgStatus.setText(err);
            return;
        }
        String info = i18n.t(
                st.cardCount + " cards • " + st.rulingCount + " rulings • " + st.compRulesCount + " rules (Updated: " + st.updatedAt + ")",
                st.cardCount + " cartas • " + st.rulingCount + " fallos • " + st.compRulesCount + " reglas (Act.: " + st.updatedAt + ")"
        );
        tvSettingsMtgInfo.setText(info);
        if (tvMtgStatus.getText().length() == 0) tvMtgStatus.setText(info);
    }

    private void runMtgSearch() {
        final String query = etMtgSearch.getText().toString().trim();
        final String fmt = spMtgFormat.getSelectedItem() != null ? spMtgFormat.getSelectedItem().toString() : "All";
        final String col = spMtgColor.getSelectedItem() != null ? spMtgColor.getSelectedItem().toString() : "ALL";

        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<MtgDatabase.Card> found = mtgDb.searchCards(query, fmt, col, 60);
                final MtgDatabase.DbStats st = mtgDb.getStats();
                final String err = mtgDb.getLastError();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        mtgResults.clear();
                        mtgResults.addAll(found);
                        mtgCardAdapter.notifyDataSetChanged();
                        if (st.cardCount == 0 && err.length() > 0) {
                            tvMtgStatus.setText(err);
                        } else if (found.isEmpty() && query.length() > 0) {
                            tvMtgStatus.setText(i18n.mtgNotFoundMessage());
                        } else {
                            tvMtgStatus.setText(i18n.t(
                                    "Showing " + found.size() + " of " + st.cardCount + " verified cards • " + st.compRulesCount + " comp rules",
                                    "Mostrando " + found.size() + " de " + st.cardCount + " cartas verificadas • " + st.compRulesCount + " reglas"
                            ));
                        }
                    }
                });
            }
        }).start();
    }

    private void showMtgResourcesMenu() {
        String[] opts = new String[]{
                i18n.t("1. WotC Comprehensive Rules (Search)", "1. Reglas Completas de WotC (Buscar)"),
                i18n.t("2. Official MTG Glossary (Keywords)", "2. Glosario Oficial MTG (Palabras Clave)"),
                i18n.t("3. Format Rules & Banlists (B&R)", "3. Formatos y Listas de Prohibidas (B&R)"),
                i18n.t("4. Offline Deck-Building Guides", "4. Guías Offline para Armar Mazos")
        };
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Offline MTG Resources", "Recursos MTG Offline"))
                .setItems(opts, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int which) {
                        if (which == 0) showCompRulesSearchDialog();
                        else if (which == 1) showGlossarySearchDialog();
                        else if (which == 2) showFormatRulesDialog();
                        else if (which == 3) showDeckGuidesDialog();
                    }
                })
                .setNegative(i18n.t("Close", "Cerrar"), null)
                .show();
    }

    private void showCompRulesSearchDialog() {
        final EditText input = makeDarkEditText(
                i18n.t("Rule number (e.g. 702.19) or keyword (e.g. priority)...", "Número (ej. 702.19) o término (ej. priority)..."), "");
        new TlamatiniDialog(this)
                .setTitle(i18n.t("WotC Comprehensive Rules", "Reglas Completas de WotC"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Search", "Buscar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        final String q = input.getText().toString().trim();
                        final List<MtgDatabase.CompRule> hits = mtgDb.searchCompRules(q, 30);
                        if (hits.isEmpty()) {
                            toast(i18n.t("No matching rules found.", "No se encontraron reglas."));
                            return;
                        }
                        String[] labels = new String[hits.size()];
                        for (int i = 0; i < hits.size(); i++) {
                            String b = hits.get(i).body;
                            if (b.length() > 75) b = b.substring(0, 75) + "…";
                            labels[i] = hits.get(i).ruleNum + " — " + b;
                        }
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(i18n.t("Comprehensive Rules (" + hits.size() + ")", "Reglas Completas (" + hits.size() + ")"))
                                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                                    @Override
                                    public void onItemClick(Dialog d2, int idx) {
                                        final MtgDatabase.CompRule r = hits.get(idx);
                                        final String full = "Rule " + r.ruleNum + "\n\n" + r.body;
                                        new TlamatiniDialog(MainActivity.this)
                                                .setTitle("Rule " + r.ruleNum)
                                                .setMessage(r.body)
                                                .setNeutral(i18n.t("Copy", "Copiar"), new TlamatiniDialog.OnClick() {
                                                    @Override
                                                    public void onClick(Dialog d3) {
                                                        copyToClipboard(full);
                                                        toast(i18n.t("Rule copied!", "¡Regla copiada!"));
                                                    }
                                                })
                                                .setPositive("OK", null)
                                                .show();
                                    }
                                })
                                .setNegative(i18n.t("Close", "Cerrar"), null)
                                .show();
                    }
                })
                .show();
    }

    private void showGlossarySearchDialog() {
        final EditText input = makeDarkEditText(
                i18n.t("Term (e.g. Trample, Stack, Commander Tax)...", "Término (ej. Trample, Stack, Deathtouch)..."), "");
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Official MTG Glossary", "Glosario Oficial MTG"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Search", "Buscar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        final String q = input.getText().toString().trim();
                        final List<MtgDatabase.GlossaryEntry> hits = mtgDb.searchGlossary(q, 35);
                        if (hits.isEmpty()) {
                            toast(i18n.t("No glossary terms found.", "No se encontraron términos."));
                            return;
                        }
                        String[] labels = new String[hits.size()];
                        for (int i = 0; i < hits.size(); i++) labels[i] = hits.get(i).term;
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(i18n.t("Glossary (" + hits.size() + ")", "Glosario (" + hits.size() + ")"))
                                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                                    @Override
                                    public void onItemClick(Dialog d2, int idx) {
                                        final MtgDatabase.GlossaryEntry ge = hits.get(idx);
                                        new TlamatiniDialog(MainActivity.this)
                                                .setTitle(ge.term)
                                                .setMessage(ge.definition)
                                                .setNeutral(i18n.t("Copy", "Copiar"), new TlamatiniDialog.OnClick() {
                                                    @Override
                                                    public void onClick(Dialog d3) {
                                                        copyToClipboard(ge.term + ": " + ge.definition);
                                                        toast(i18n.t("Copied!", "¡Copiado!"));
                                                    }
                                                })
                                                .setPositive("OK", null)
                                                .show();
                                    }
                                })
                                .setNegative(i18n.t("Close", "Cerrar"), null)
                                .show();
                    }
                })
                .show();
    }

    private void showFormatRulesDialog() {
        final List<MtgDatabase.FormatRule> list = mtgDb.listFormatRules();
        if (list.isEmpty()) {
            toast(i18n.t("Format rules not loaded yet.", "Reglas de formato aún no cargadas."));
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) labels[i] = list.get(i).title;
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Format Rules & Banlists", "Formatos y Listas Prohibidas"))
                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int idx) {
                        final MtgDatabase.FormatRule fr = list.get(idx);
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(fr.title)
                                .setMessage(fr.summary)
                                .setNeutral(i18n.t("Copy", "Copiar"), new TlamatiniDialog.OnClick() {
                                    @Override
                                    public void onClick(Dialog d2) {
                                        copyToClipboard(fr.title + "\n\n" + fr.summary);
                                        toast(i18n.t("Format rules copied!", "¡Reglas copiadas!"));
                                    }
                                })
                                .setPositive("OK", null)
                                .show();
                    }
                })
                .setNegative(i18n.t("Close", "Cerrar"), null)
                .show();
    }

    private void showDeckGuidesDialog() {
        final List<MtgDatabase.DeckGuide> guides = mtgDb.listDeckGuides();
        if (guides.isEmpty()) {
            toast(i18n.t("Deck guides not loaded yet.", "Guías de mazo aún no cargadas."));
            return;
        }
        String[] labels = new String[guides.size()];
        for (int i = 0; i < guides.size(); i++) labels[i] = guides.get(i).title;
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Offline Deck-Building Guides", "Guías Offline de Mazos"))
                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int idx) {
                        final MtgDatabase.DeckGuide g = guides.get(idx);
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(g.title)
                                .setMessage(g.body)
                                .setNeutral(i18n.t("Copy", "Copiar"), new TlamatiniDialog.OnClick() {
                                    @Override
                                    public void onClick(Dialog d2) {
                                        copyToClipboard(g.title + "\n\n" + g.body);
                                        toast(i18n.t("Guide copied!", "¡Guía copiada!"));
                                    }
                                })
                                .setPositive("OK", null)
                                .show();
                    }
                })
                .setNegative(i18n.t("Close", "Cerrar"), null)
                .show();
    }

    private void showMtgCardDialog(final MtgDatabase.Card card) {
        final List<MtgDatabase.Ruling> rulings = mtgDb.getRulings(card.oracleId);
        final String fullText = card.formatCardSummary(rulings);

        new TlamatiniDialog(this)
                .setTitle(card.name)
                .setMessage(fullText)
                .setNegative(i18n.t("Ask AI", "Preguntar IA"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        selectTab(TAB_CHATS);
                        if (!inConversation) startNewChat();
                        etPrompt.setText(i18n.t(
                                "Explain \"" + card.name + "\" and how to play it",
                                "Explica \"" + card.name + "\" y cómo jugarla"
                        ));
                        etPrompt.setSelection(etPrompt.getText().length());
                    }
                })
                .setNeutral(i18n.t("Copy", "Copiar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        copyToClipboard(fullText);
                        toast(i18n.t("Card & rulings copied!", "¡Carta y reglas copiadas!"));
                    }
                })
                .setPositive(i18n.t("+ Deck", "+ Mazo"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        addCardToActiveOrChooseDeck(card.name);
                    }
                })
                .show();
    }

    private void attachMtgUpdateListener() {
        if (updateManager == null) return;
        updateManager.setListener(new MtgUpdateManager.Listener() {
            @Override
            public void onUpdateProgress(String status) {
                if (isFinishing()) return;
                tvStatus.setText("● MTG: " + status);
                tvMtgStatus.setText(status);
                tvSettingsMtgInfo.setText(status);
            }

            @Override
            public void onUpdateFinished(boolean success, String finalStatus) {
                if (isFinishing()) return;
                refreshMtgInfoLabels();
                runMtgSearch();
                refreshDeckView();
                MtgDatabase.DbStats st = mtgDb.getStats();
                setStatus("● Offline • " + activeModelName + " • MTG (" + st.cardCount + ")");
                toast(success
                        ? i18n.t("MTG Database updated!", "¡Base MTG actualizada!")
                        : i18n.t("MTG update could not finish. Previous database kept safely.", "La actualización MTG no pudo terminar. Tu base anterior sigue intacta."));
            }
        });
    }

    private void confirmAndRunMtgUpdate() {
        if (updateManager.isUpdating()) {
            toast(i18n.t("Update already running in background…", "Actualización en curso en segundo plano…"));
            return;
        }
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Update MTG Database?", "¿Actualizar Base MTG?"))
                .setMessage(i18n.t(
                        "Connects to Scryfall official API now to download the latest Oracle Cards, Rulings & Banlists (~30 MB). Takes 1–3 minutes.\n\nSafe to switch apps or exit — the update continues cleanly in the background without error.",
                        "Se conectará a la API oficial de Scryfall para descargar las últimas cartas, reglas y listas prohibidas (~30 MB). Toma 1–3 minutos.\n\nPuedes salir de la app sin problema: la actualización continúa en segundo plano sin errores."
                ))
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Update Now", "Actualizar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        runOnlineMtgUpdate();
                    }
                })
                .show();
    }

    private void runOnlineMtgUpdate() {
        attachMtgUpdateListener();
        if (!updateManager.startUpdate()) {
            toast(i18n.t("Update already running…", "Actualización en curso…"));
        }
    }

    // ==================== DECK BUILDER (WITH STATS, MANA CURVE, QUICK ADD & AI ANALYZE) ====================

    private void refreshDeckView() {
        if (appDb == null) return;
        List<AppDatabase.Deck> decks = appDb.listDecks();
        long savedDeck = prefs.getLong(KEY_ACTIVE_DECK, -1);
        AppDatabase.Deck active = null;
        for (AppDatabase.Deck d : decks) {
            if (d.id == savedDeck) { active = d; break; }
        }
        if (active == null && !decks.isEmpty()) active = decks.get(0);

        if (active == null) {
            currentDeckId = -1;
            btnSelectDeck.setText(i18n.t("No Deck (Tap + Deck)", "Sin Mazo (Toca + Mazo)"));
            tvDeckSummary.setText(i18n.t("Create a deck to track cards & mana curve offline.", "Crea un mazo para ver cartas y curva de maná sin internet."));
            tvDeckCurve.setText("");
            currentDeckCards.clear();
            deckCardAdapter.notifyDataSetChanged();
            return;
        }
        currentDeckId = active.id;
        prefs.edit().putLong(KEY_ACTIVE_DECK, currentDeckId).apply();
        btnSelectDeck.setText("▼ " + active.name);

        currentDeckCards.clear();
        currentDeckCards.addAll(appDb.getDeckCards(currentDeckId));
        deckCardAdapter.notifyDataSetChanged();

        // Compute Lands / Creatures / Spells + Mana Curve directly from mtg.db
        int lands = 0, creatures = 0, spells = 0;
        int[] curve = new int[7]; // 0..6+
        if (mtgDb != null && mtgDb.isReady()) {
            for (AppDatabase.DeckEntry e : currentDeckCards) {
                MtgDatabase.Card c = mtgDb.findExactByName(e.cardName);
                if (c == null) continue;
                String tl = c.typeLine != null ? c.typeLine.toLowerCase(Locale.US) : "";
                if (tl.contains("land")) {
                    lands += e.qty;
                } else {
                    if (tl.contains("creature")) creatures += e.qty;
                    else spells += e.qty;
                    int cmcIdx = Math.max(0, Math.min(6, (int) Math.round(c.cmc)));
                    curve[cmcIdx] += e.qty;
                }
            }
        }
        tvDeckSummary.setText(active.format.toUpperCase(Locale.US) + " • " + active.colors + " • "
                + active.totalCards + " " + i18n.t("cards", "cartas")
                + "  (" + i18n.t("Lands ", "Tierras ") + lands
                + " | " + i18n.t("Creatures ", "Criaturas ") + creatures
                + " | " + i18n.t("Spells ", "Hechizos ") + spells + ")");
        tvDeckCurve.setText(i18n.t("Mana Curve: ", "Curva Maná: ")
                + "0:" + curve[0] + "  1:" + curve[1] + "  2:" + curve[2]
                + "  3:" + curve[3] + "  4:" + curve[4] + "  5:" + curve[5] + "  6+:" + curve[6]);
    }

    private void showDeckPickerDialog() {
        final List<AppDatabase.Deck> decks = appDb.listDecks();
        if (decks.isEmpty()) { showCreateDeckDialog(); return; }
        String[] names = new String[decks.size()];
        for (int i = 0; i < decks.size(); i++) {
            AppDatabase.Deck d = decks.get(i);
            names[i] = d.name + " (" + d.format + ", " + d.colors + ", " + d.totalCards + ")";
        }
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Select Deck", "Seleccionar Mazo"))
                .setItems(names, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int which) {
                        prefs.edit().putLong(KEY_ACTIVE_DECK, decks.get(which).id).apply();
                        refreshDeckView();
                    }
                })
                .show();
    }

    private void showCreateDeckDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        final EditText etName = makeDarkEditText(i18n.t("Deck Name", "Nombre del Mazo"), "");
        box.addView(etName);

        final Spinner spFmt = new Spinner(this);
        final String[] fmts = new String[]{"commander", "standard", "modern", "pioneer", "pauper", "legacy", "vintage"};
        spFmt.setAdapter(makeDarkSpinnerAdapter(fmts));
        spFmt.setBackgroundResource(R.drawable.bg_input);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        slp.topMargin = dp(8);
        slp.bottomMargin = dp(8);
        spFmt.setLayoutParams(slp);
        box.addView(spFmt);

        final EditText etColors = makeDarkEditText(i18n.t("Colors e.g. BG, UR, WUBRG", "Colores ej. BG, UR, WUBRG"), "BG");
        box.addView(etColors);

        new TlamatiniDialog(this)
                .setTitle(i18n.t("Create New Deck", "Crear Nuevo Mazo"))
                .setView(box)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Create", "Crear"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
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
                .show();
    }

    private void showQuickAddCardToDeckDialog() {
        if (currentDeckId <= 0) { showCreateDeckDialog(); return; }
        final EditText input = makeDarkEditText(i18n.t("Type MTG card name...", "Escribe nombre de carta MTG..."), "");
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Add Verified Card to Deck", "Agregar Carta Verificada"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Search", "Buscar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String q = input.getText().toString().trim();
                        if (q.length() == 0) return;
                        final List<MtgDatabase.Card> matches = mtgDb.searchCards(q, "All", "ALL", 20);
                        if (matches.isEmpty()) {
                            toast(i18n.mtgNotFoundMessage());
                            return;
                        }
                        String[] labels = new String[matches.size()];
                        for (int i = 0; i < matches.size(); i++) {
                            labels[i] = matches.get(i).name + "  " + matches.get(i).manaCost;
                        }
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(i18n.t("Tap card to add (+1)", "Toca para agregar (+1)"))
                                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                                    @Override
                                    public void onItemClick(Dialog d2, int which) {
                                        appDb.addCardToDeck(currentDeckId, matches.get(which).name, 1);
                                        refreshDeckView();
                                        toast(i18n.t("Added: ", "Agregada: ") + matches.get(which).name);
                                    }
                                })
                                .setNegative(i18n.t("Close", "Cerrar"), null)
                                .show();
                    }
                })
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

    private void showDeckSuggestDialog() {
        if (currentDeckId <= 0) { showCreateDeckDialog(); return; }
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
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Verified Suggestions (" + targetDeck.format + ")", "Sugerencias Verificadas (" + targetDeck.format + ")"))
                .setItems(labels, new TlamatiniDialog.OnItemClick() {
                    @Override
                    public void onItemClick(Dialog d, int which) {
                        final List<MtgDatabase.Card> picks = mtgDb.suggestCardsForDeck(
                                targetDeck.format, targetDeck.colors, roles[which], 25
                        );
                        if (picks.isEmpty()) { toast(i18n.mtgNotFoundMessage()); return; }
                        String[] cardLabels = new String[picks.size()];
                        for (int i = 0; i < picks.size(); i++) {
                            MtgDatabase.Card c = picks.get(i);
                            cardLabels[i] = c.name + " " + c.manaCost + " — " + c.typeLine;
                        }
                        new TlamatiniDialog(MainActivity.this)
                                .setTitle(i18n.t("Tap card to add (+1)", "Toca para agregar (+1)"))
                                .setItems(cardLabels, new TlamatiniDialog.OnItemClick() {
                                    @Override
                                    public void onItemClick(Dialog d2, int idx) {
                                        appDb.addCardToDeck(currentDeckId, picks.get(idx).name, 1);
                                        refreshDeckView();
                                        toast(i18n.t("Added: ", "Agregada: ") + picks.get(idx).name);
                                    }
                                })
                                .setNegative(i18n.t("Close", "Cerrar"), null)
                                .show();
                    }
                })
                .show();
    }

    private void analyzeDeckWithAi() {
        if (currentDeckCards.isEmpty()) {
            toast(i18n.t("Add cards to your deck first.", "Agrega cartas a tu mazo primero."));
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(i18n.t("Give strategy tips for my deck: ", "Dame consejos de estrategia para mi mazo: "));
        int max = Math.min(currentDeckCards.size(), 12);
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(", ");
            sb.append(currentDeckCards.get(i).qty).append("x ").append(currentDeckCards.get(i).cardName);
        }
        selectTab(TAB_CHATS);
        startNewChat();
        etPrompt.setText(sb.toString());
        etPrompt.setSelection(etPrompt.getText().length());
    }

    private void showImportDecklistDialog() {
        if (currentDeckId <= 0) { showCreateDeckDialog(); return; }
        final EditText input = makeDarkEditText("1 Sol Ring\n1 Rhystic Study\n4 Lightning Bolt", "");
        input.setMinLines(5);
        input.setGravity(Gravity.TOP | Gravity.START);
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Import Plain-Text Decklist", "Importar Lista de Mazo"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Import & Verify", "Importar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String[] lines = input.getText().toString().split("\\r?\\n");
                        Pattern p = Pattern.compile("^(\\d+)x?\\s+(.+)$");
                        int added = 0, missing = 0;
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
                        toast(i18n.t(
                                "Imported " + added + " verified cards" + (missing > 0 ? " (" + missing + " not in DB)" : ""),
                                "Importadas " + added + " cartas verificadas" + (missing > 0 ? " (" + missing + " no encontradas)" : "")
                        ));
                    }
                })
                .show();
    }

    private void copyCurrentDecklist() {
        if (currentDeckCards.isEmpty()) {
            toast(i18n.t("Deck is empty.", "El mazo está vacío."));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (AppDatabase.DeckEntry e : currentDeckCards) sb.append(e.qty).append(" ").append(e.cardName).append("\n");
        copyToClipboard(sb.toString().trim());
        toast(i18n.t("Decklist copied!", "¡Lista del mazo copiada!"));
    }

    private void confirmDeleteCurrentDeck() {
        if (currentDeckId <= 0) return;
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Delete Deck?", "¿Borrar Mazo?"))
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setDestructive(i18n.t("Delete", "Borrar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        appDb.deleteDeck(currentDeckId);
                        refreshDeckView();
                    }
                })
                .show();
    }

    // ==================== LIFE COUNTER (KEEP AWAKE + MANA TINTED CARDS) ====================

    private void updateKeepAwakeFlag() {
        if (lifeKeepAwake && currentTab == TAB_LIFE) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void updateLifeAwakeButton() {
        btnLifeAwake.setText(lifeKeepAwake
                ? i18n.t("Awake: ON", "Pantalla: ON")
                : i18n.t("Awake: Off", "Pantalla: Off"));
        btnLifeAwake.setBackgroundResource(lifeKeepAwake ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
        btnLifeAwake.setTextColor(Color.parseColor(lifeKeepAwake ? "#2ECC71" : "#9AAAB8"));
    }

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

    private int getPlayerTint(int colorIdx) {
        switch (colorIdx) {
            case 1: return Color.parseColor("#2A2820"); // White tint
            case 2: return Color.parseColor("#162333"); // Blue tint
            case 3: return Color.parseColor("#221A2B"); // Black tint
            case 4: return Color.parseColor("#2E1919"); // Red tint
            case 5: return Color.parseColor("#152920"); // Green tint
            default: return Color.parseColor("#171F26"); // Obsidian
        }
    }

    private void renderLifePlayers() {
        if (containerPlayers == null) return;
        containerPlayers.removeAllViews();
        for (int i = 0; i < lifePlayerCount; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(getPlayerTint(playerColors[idx]));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            card.setLayoutParams(lp);

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvName = new TextView(this);
            tvName.setText(playerNames[idx] + " ✎");
            tvName.setTextColor(Color.parseColor("#D4AF37"));
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvName.setTypeface(null, android.graphics.Typeface.BOLD);
            tvName.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tvName.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showEditPlayerDialog(idx);
                }
            });

            TextView tvLife = new TextView(this);
            tvLife.setText(String.valueOf(playerLife[idx]));
            tvLife.setTextColor(Color.parseColor("#2ECC71"));
            tvLife.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f);
            tvLife.setTypeface(null, android.graphics.Typeface.BOLD);

            topRow.addView(tvName);
            topRow.addView(tvLife);
            card.addView(topRow);

            LinearLayout lifeRow = new LinearLayout(this);
            lifeRow.setOrientation(LinearLayout.HORIZONTAL);
            int[] deltas = new int[]{-5, -1, +1, +5};
            for (final int d : deltas) {
                Button b = new Button(this);
                b.setText(d > 0 ? ("+" + d) : String.valueOf(d));
                b.setTextColor(Color.parseColor(d > 0 ? "#2ECC71" : "#F2F5F8"));
                b.setBackgroundResource(d > 0 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(42), 1f);
                blp.setMargins(dp(3), dp(8), dp(3), dp(4));
                b.setLayoutParams(blp);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { playerLife[idx] += d; renderLifePlayers(); }
                });
                lifeRow.addView(b);
            }
            card.addView(lifeRow);

            LinearLayout subRow = new LinearLayout(this);
            subRow.setOrientation(LinearLayout.HORIZONTAL);
            Button bCmdM = makeMiniBtn("Cmdr −");
            bCmdM.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerCmdr[idx] = Math.max(0, playerCmdr[idx] - 1); renderLifePlayers(); } });
            Button bCmdP = makeMiniBtn("Cmdr: " + playerCmdr[idx] + " +");
            bCmdP.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerCmdr[idx]++; renderLifePlayers(); } });
            Button bPoiM = makeMiniBtn(i18n.t("Poison −", "Veneno −"));
            bPoiM.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerPoison[idx] = Math.max(0, playerPoison[idx] - 1); renderLifePlayers(); } });
            Button bPoiP = makeMiniBtn(i18n.t("Poison: ", "Veneno: ") + playerPoison[idx] + " +");
            bPoiP.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { playerPoison[idx]++; renderLifePlayers(); } });

            subRow.addView(bCmdM);
            subRow.addView(bCmdP);
            subRow.addView(bPoiM);
            subRow.addView(bPoiP);
            card.addView(subRow);

            containerPlayers.addView(card);
        }
    }

    private void showEditPlayerDialog(final int idx) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        final EditText et = makeDarkEditText(i18n.t("Player Name", "Nombre del Jugador"), playerNames[idx]);
        box.addView(et);

        final Spinner sp = new Spinner(this);
        String[] cols = new String[]{
                i18n.t("Obsidian (Default)", "Obsidiana"),
                i18n.t("White (Plains)", "Blanco"),
                i18n.t("Blue (Island)", "Azul"),
                i18n.t("Black (Swamp)", "Negro"),
                i18n.t("Red (Mountain)", "Rojo"),
                i18n.t("Green (Forest)", "Verde")
        };
        sp.setAdapter(makeDarkSpinnerAdapter(cols));
        sp.setSelection(playerColors[idx]);
        sp.setBackgroundResource(R.drawable.bg_input);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        slp.topMargin = dp(8);
        sp.setLayoutParams(slp);
        box.addView(sp);

        new TlamatiniDialog(this)
                .setTitle(i18n.t("Customize Player", "Personalizar Jugador"))
                .setView(box)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Save", "Guardar"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String n = et.getText().toString().trim();
                        if (n.length() > 0) playerNames[idx] = n;
                        playerColors[idx] = sp.getSelectedItemPosition();
                        renderLifePlayers();
                    }
                })
                .show();
    }

    private Button makeMiniBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setTextColor(Color.parseColor("#D4AF37"));
        b.setBackgroundResource(R.drawable.bg_chip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        lp.setMargins(dp(2), dp(6), dp(2), dp(2));
        b.setLayoutParams(lp);
        return b;
    }

    // ==================== SETTINGS, PRESETS, PIN & BACKUP ====================

    private void setMaxTokensPreset(int val) {
        maxTokens = val;
        etSettingsMaxTokens.setText(String.valueOf(val));
        prefs.edit().putInt(KEY_MAX_TOKENS, maxTokens).apply();
        highlightPresets();
    }

    private void setTempPreset(float val) {
        temperature = val;
        etSettingsTemp.setText(String.valueOf(val));
        prefs.edit().putFloat(KEY_TEMP, temperature).apply();
        highlightPresets();
    }

    private void setCpuThreadsPreset(int val) {
        if (isGenerating || isModelLoading) {
            toast(i18n.t("Wait for the AI to finish first.", "Espera a que la IA termine primero."));
            return;
        }
        int maxCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int clamped = Math.max(1, Math.min(val, maxCores));
        cpuThreads = clamped;
        prefs.edit().putInt(KEY_CPU_THREADS, cpuThreads).apply();
        highlightPresets();
        toast(i18n.t("CPU Threads set to " + clamped + ". Reloading AI…", "Hilos CPU: " + clamped + ". Recargando IA…"));
        if (engine.nativeIsLoaded()) {
            new Thread(new Runnable() { @Override public void run() { loadAiModelInternal(); } }).start();
        }
    }

    private void highlightPresets() {
        btnTokShort.setBackgroundResource(maxTokens <= 140 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
        btnTokMed.setBackgroundResource(maxTokens > 140 && maxTokens <= 300 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
        btnTokLong.setBackgroundResource(maxTokens > 300 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);

        btnTempFocused.setBackgroundResource(temperature <= 0.45f ? R.drawable.bg_chip_gold : R.drawable.bg_chip);
        btnTempBalanced.setBackgroundResource(temperature > 0.45f && temperature <= 0.85f ? R.drawable.bg_chip_gold : R.drawable.bg_chip);
        btnTempCreative.setBackgroundResource(temperature > 0.85f ? R.drawable.bg_chip_gold : R.drawable.bg_chip);

        btnThreads2.setBackgroundResource(cpuThreads <= 2 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
        btnThreads3.setBackgroundResource(cpuThreads == 3 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
        btnThreads4.setBackgroundResource(cpuThreads >= 4 ? R.drawable.bg_chip_jade : R.drawable.bg_chip);
    }

    private void refreshSettingsFields() {
        boolean loaded = engine != null && engine.nativeIsLoaded();
        String state = loaded ? i18n.t("Active", "Activa") : i18n.t("Unloaded (RAM Freed)", "Descargada (RAM Libre)");
        String ram = getDeviceRamSummary();
        tvSettingsModelInfo.setText(activeModelName + " • " + state + (ram.length() > 0 ? " • " + ram : ""));
        btnToggleRam.setText(loaded
                ? i18n.t("Free RAM (Unload AI)", "Liberar RAM (Descargar IA)")
                : i18n.t("Reload AI Model", "Recargar Modelo IA"));

        etSettingsSysPrompt.setText(systemPrompt.length() > 0 ? systemPrompt : i18n.defaultSystemPrompt());
        etSettingsExtraPrompt.setText(extraPrompt);
        etSettingsMaxTokens.setText(String.valueOf(maxTokens));
        etSettingsTemp.setText(String.valueOf(temperature));
        etSettingsCtx.setText(String.valueOf(ctxSize));
        highlightPresets();
        refreshMtgInfoLabels();
    }

    private void saveAiSettings() {
        String enteredSys = etSettingsSysPrompt.getText().toString().trim();
        systemPrompt = enteredSys.equals(i18n.defaultSystemPrompt()) ? "" : enteredSys;
        extraPrompt = etSettingsExtraPrompt.getText().toString().trim();

        int oldCtx = ctxSize;
        try { maxTokens = Math.max(32, Math.min(1024, Integer.parseInt(etSettingsMaxTokens.getText().toString().trim()))); } catch (Exception ignored) { }
        try { temperature = Math.max(0.0f, Math.min(2.0f, Float.parseFloat(etSettingsTemp.getText().toString().trim()))); } catch (Exception ignored) { }
        try { ctxSize = Math.max(256, Math.min(2048, Integer.parseInt(etSettingsCtx.getText().toString().trim()))); } catch (Exception ignored) { }

        prefs.edit()
                .putString(KEY_SYS_PROMPT, systemPrompt)
                .putString(KEY_EXTRA_PROMPT, extraPrompt)
                .putInt(KEY_MAX_TOKENS, maxTokens)
                .putFloat(KEY_TEMP, temperature)
                .putInt(KEY_CTX, ctxSize)
                .apply();

        highlightPresets();
        toast(i18n.t("AI settings saved!", "¡Ajustes de IA guardados!"));
        if (ctxSize != oldCtx && engine.nativeIsLoaded()) {
            new Thread(new Runnable() { @Override public void run() { loadAiModelInternal(); } }).start();
        }
    }

    private void showSetPinDialog() {
        final EditText input = makeDarkEditText(i18n.t("Enter 4–6 digit PIN", "Ingresa PIN de 4–6 dígitos"), "");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Set Daily PIN Lock", "Configurar PIN Diario"))
                .setView(input)
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setPositive(i18n.t("Save PIN", "Guardar PIN"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        String p = input.getText().toString().trim();
                        if (p.length() < 4 || p.length() > 8) {
                            toast(i18n.t("PIN must be 4–8 digits.", "El PIN debe tener 4–8 dígitos."));
                            return;
                        }
                        sec.setPin(p);
                        toast(i18n.t("Daily PIN enabled!", "¡PIN diario activado!"));
                    }
                })
                .show();
    }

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
            new TlamatiniDialog(this)
                    .setTitle(i18n.t("Backup Exported", "Respaldo Exportado"))
                    .setMessage(i18n.t(
                            "Saved to:\n" + out.getAbsolutePath() + "\n\n(Also copied to clipboard!)",
                            "Guardado en:\n" + out.getAbsolutePath() + "\n\n(¡También copiado al portapapeles!)"
                    ))
                    .setPositive("OK", null)
                    .show();
        } catch (Exception e) {
            toast(i18n.t("Backup failed: ", "Error de respaldo: ") + e.getMessage());
        }
    }

    private void confirmDeleteAllChats() {
        new TlamatiniDialog(this)
                .setTitle(i18n.t("Delete All Chats?", "¿Borrar Todos los Chats?"))
                .setMessage(i18n.t(
                        "This permanently removes all saved conversations.",
                        "Esto borrará permanentemente todas las conversaciones guardadas."
                ))
                .setNegative(i18n.t("Cancel", "Cancelar"), null)
                .setDestructive(i18n.t("Delete All", "Borrar Todo"), new TlamatiniDialog.OnClick() {
                    @Override
                    public void onClick(Dialog d) {
                        appDb.deleteAllChats();
                        currentChatId = -1;
                        showChatsListView();
                        toast(i18n.t("All chats deleted.", "Todos los chats borrados."));
                    }
                })
                .show();
    }

    // ==================== FILE PICKER ====================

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
        if (requestCode == REQ_PICK_GGUF) importCustomGguf(uri);
        else if (requestCode == REQ_PICK_BACKUP) restoreBackupFromUri(uri);
    }

    private void importCustomGguf(final Uri uri) {
        isModelLoading = true;
        updateSendControls();
        setStatus(i18n.t("● Importing custom .gguf...", "● Importando .gguf personalizado..."));
        new Thread(new Runnable() {
            @Override
            public void run() {
                String name = queryFileName(uri);
                File dest = new File(StorageHelper.getLargeDataDir(MainActivity.this), "imported_model.gguf");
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
                    StorageHelper.cleanupOldInternalFile(MainActivity.this, "imported_model.gguf", dest);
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
                    setStatus(i18n.t("● Import failed.", "● Error al importar."));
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
            refreshChatsList();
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

    private ArrayAdapter<String> makeDarkSpinnerAdapter(String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner_selected, items);
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown);
        return adapter;
    }

    private EditText makeDarkEditText(String hint, String initial) {
        EditText et = new EditText(this);
        et.setHint(hint);
        if (initial != null && initial.length() > 0) et.setText(initial);
        et.setTextColor(Color.parseColor("#F2F5F8"));
        et.setHintTextColor(Color.parseColor("#9AAAB8"));
        et.setBackgroundResource(R.drawable.bg_input);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        return et;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Tlamatini", text));
    }

    private void setStatus(final String text) {
        runOnUiThread(new Runnable() { @Override public void run() { tvStatus.setText(text); } });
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

    private boolean isListAtBottom() {
        int count = chatAdapter.getCount();
        if (count == 0) return true;
        int lastVisible = listView.getLastVisiblePosition();
        if (lastVisible < count - 1) return false;
        View lastChild = listView.getChildAt(listView.getChildCount() - 1);
        if (lastChild == null) return true;
        return lastChild.getBottom() <= (listView.getHeight() - listView.getPaddingBottom() + dp(24));
    }

    private boolean updateLastBubbleTextDirect(String text) {
        int lastIdx = chatAdapter.getCount() - 1;
        if (lastIdx < 0) return false;
        int firstVis = listView.getFirstVisiblePosition();
        int lastVis = listView.getLastVisiblePosition();
        if (lastIdx >= firstVis && lastIdx <= lastVis) {
            View row = listView.getChildAt(lastIdx - firstVis);
            if (row != null) {
                TextView tv = row.findViewById(R.id.tvMessage);
                if (tv != null) {
                    tv.setText(text);
                    return true;
                }
            }
        }
        return false;
    }

    private void scrollToBottom() {
        listView.post(new Runnable() {
            @Override
            public void run() {
                int count = chatAdapter.getCount();
                if (count > 0) {
                    // Negative offset pins cleanly to the BOTTOM line of tall messages (fixes top-snap glitch!)
                    listView.setSelectionFromTop(count - 1, -100000);
                }
            }
        });
    }

    private void scrollToBottomIfPinned() {
        if (!userScrolledUp && !userTouchingList) {
            scrollToBottom();
        }
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); } });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (updateManager != null) {
            updateManager.setListener(null);
        }
        if (isFinishing()) {
            if (engine != null) {
                engine.nativeStop();
                engine.nativeUnload();
            }
            // Note: Do NOT close mtgDb here — MtgUpdateManager owns the singleton so background
            // MTG updates keep running safely even if the user exits the app mid-update!
            if (appDb != null) appDb.close();
        }
    }
}
