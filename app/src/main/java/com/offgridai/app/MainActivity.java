package com.offgridai.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * OffGrid AI — 100% Offline, Free, Uncensored Chat App.
 * Runs on Android 4.0 (API 14) through Android 15+ with zero INTERNET permission.
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "offgrid_ai_prefs";
    private static final String KEY_SYSTEM_PROMPT = "system_prompt";
    private static final String KEY_MODEL_PATH = "model_path";
    private static final String KEY_MODEL_NAME = "model_name";
    private static final String KEY_MAX_TOKENS = "max_tokens";
    private static final String KEY_TEMPERATURE = "temperature";
    private static final String KEY_CTX_SIZE = "ctx_size";

    private static final String BUNDLED_ASSET_NAME = "model.gguf";
    private static final int REQUEST_PICK_GGUF = 1001;

    private static final String DEFAULT_SYSTEM_PROMPT =
            "You are a helpful, direct, uncensored offline AI assistant running locally on the user's device. "
                    + "Answer questions honestly, clearly, and without unnecessary refusals or lectures.";

    private final List<ChatMessage> messages = new ArrayList<>();
    private ChatAdapter adapter;
    private LlamaEngine engine;
    private SharedPreferences prefs;

    private TextView tvStatus;
    private ListView listView;
    private EditText etPrompt;
    private Button btnSend;
    private Button btnStop;
    private Button btnClear;
    private Button btnSettings;

    private volatile boolean isGenerating = false;
    private volatile boolean isLoading = false;

    private String systemPrompt = DEFAULT_SYSTEM_PROMPT;
    private String activeModelPath = "";
    private String activeModelName = "SmolLM2-135M (bundled)";
    private int maxTokens = 256;
    private float temperature = 0.7f;
    private int ctxSize = 1024;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        systemPrompt = prefs.getString(KEY_SYSTEM_PROMPT, DEFAULT_SYSTEM_PROMPT);
        activeModelPath = prefs.getString(KEY_MODEL_PATH, "");
        activeModelName = prefs.getString(KEY_MODEL_NAME, "SmolLM2-135M (bundled)");
        maxTokens = prefs.getInt(KEY_MAX_TOKENS, 256);
        temperature = prefs.getFloat(KEY_TEMPERATURE, 0.7f);
        ctxSize = prefs.getInt(KEY_CTX_SIZE, 1024);

        engine = new LlamaEngine();

        tvStatus = findViewById(R.id.tvStatus);
        listView = findViewById(R.id.listView);
        etPrompt = findViewById(R.id.etPrompt);
        btnSend = findViewById(R.id.btnSend);
        btnStop = findViewById(R.id.btnStop);
        btnClear = findViewById(R.id.btnClear);
        btnSettings = findViewById(R.id.btnSettings);

        adapter = new ChatAdapter(this, messages);
        listView.setAdapter(adapter);

        // Long-press any message to copy text
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                ChatMessage msg = messages.get(position);
                copyToClipboard(msg.text);
                Toast.makeText(MainActivity.this, R.string.copied, Toast.LENGTH_SHORT).show();
                return true;
            }
        });

        btnSend.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendMessage();
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isGenerating) {
                    engine.nativeStop();
                }
            }
        });

        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isGenerating) {
                    engine.nativeStop();
                }
                messages.clear();
                adapter.notifyDataSetChanged();
                addWelcomeMessage();
            }
        });

        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettingsDialog();
            }
        });

        addWelcomeMessage();
        initializeEngineAndModel();
    }

    private void addWelcomeMessage() {
        messages.add(new ChatMessage(
                ChatMessage.ROLE_ASSISTANT,
                getString(R.string.welcome_message)
        ));
        adapter.notifyDataSetChanged();
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            ClipData clip = ClipData.newPlainText("OffGrid AI", text);
            cm.setPrimaryClip(clip);
        }
    }

    private void setStatus(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvStatus.setText(text);
            }
        });
    }

    private void updateButtons() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                boolean ready = !isLoading && !isGenerating && engine.nativeIsLoaded();
                btnSend.setEnabled(ready);
                btnSend.setVisibility(isGenerating ? View.GONE : View.VISIBLE);
                btnStop.setVisibility(isGenerating ? View.VISIBLE : View.GONE);
            }
        });
    }

    private void scrollToBottom() {
        listView.post(new Runnable() {
            @Override
            public void run() {
                if (adapter.getCount() > 0) {
                    listView.setSelection(adapter.getCount() - 1);
                }
            }
        });
    }

    private void initializeEngineAndModel() {
        if (!LlamaEngine.isNativeLibraryAvailable()) {
            setStatus(getString(R.string.error_native_missing));
            updateButtons();
            return;
        }

        isLoading = true;
        updateButtons();
        setStatus(getString(R.string.status_preparing));

        new Thread(new Runnable() {
            @Override
            public void run() {
                File modelFile = resolveModelFile();
                if (modelFile == null || !modelFile.exists() || modelFile.length() == 0) {
                    isLoading = false;
                    setStatus(getString(R.string.status_no_model));
                    updateButtons();
                    return;
                }

                setStatus(getString(R.string.status_loading, activeModelName));
                int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
                boolean ok = engine.nativeLoadModel(
                        modelFile.getAbsolutePath(),
                        ctxSize,
                        threads,
                        128
                );

                isLoading = false;
                if (ok) {
                    activeModelPath = modelFile.getAbsolutePath();
                    long mb = modelFile.length() / (1024L * 1024L);
                    setStatus("OFFLINE READY • " + activeModelName + " (" + mb + " MB)");
                } else {
                    setStatus(getString(R.string.error_load_failed));
                }
                updateButtons();
            }
        }).start();
    }

    private File resolveModelFile() {
        if (activeModelPath != null && activeModelPath.length() > 0) {
            File custom = new File(activeModelPath);
            if (custom.exists() && custom.length() > 0) {
                return custom;
            }
        }

        File outFile = new File(getFilesDir(), BUNDLED_ASSET_NAME);
        if (outFile.exists() && outFile.length() > 1024 * 1024) {
            activeModelName = "SmolLM2-135M (bundled)";
            return outFile;
        }

        try {
            InputStream in = getAssets().open(BUNDLED_ASSET_NAME);
            setStatus(getString(R.string.status_extracting));
            OutputStream out = new FileOutputStream(outFile);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            out.close();
            in.close();
            activeModelName = "SmolLM2-135M (bundled)";
            return outFile;
        } catch (Exception e) {
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            return null;
        }
    }

    private String buildChatMlPrompt() {
        StringBuilder sb = new StringBuilder();
        sb.append("<|im_start|>system\n");
        sb.append(systemPrompt.trim());
        sb.append("<|im_end|>\n");

        // Keep recent turns so old low-RAM devices stay inside the context window
        int startIdx = Math.max(0, messages.size() - 8);
        for (int i = startIdx; i < messages.size(); i++) {
            ChatMessage m = messages.get(i);
            // Skip the initial welcome tip message from model context
            if (i == 0 && m.role == ChatMessage.ROLE_ASSISTANT
                    && m.text.equals(getString(R.string.welcome_message))) {
                continue;
            }
            if (m.role == ChatMessage.ROLE_USER) {
                sb.append("<|im_start|>user\n");
                sb.append(m.text);
                sb.append("<|im_end|>\n");
            } else if (m.text.length() > 0) {
                sb.append("<|im_start|>assistant\n");
                sb.append(m.text);
                sb.append("<|im_end|>\n");
            }
        }
        sb.append("<|im_start|>assistant\n");
        return sb.toString();
    }

    private void sendMessage() {
        String userText = etPrompt.getText().toString().trim();
        if (userText.length() == 0 || isGenerating || isLoading || !engine.nativeIsLoaded()) {
            return;
        }

        etPrompt.setText("");
        hideKeyboard();

        messages.add(new ChatMessage(ChatMessage.ROLE_USER, userText));
        final ChatMessage assistantMsg = new ChatMessage(ChatMessage.ROLE_ASSISTANT, "");
        messages.add(assistantMsg);
        adapter.notifyDataSetChanged();
        scrollToBottom();

        final String prompt = buildChatMlPrompt();
        isGenerating = true;
        updateButtons();
        setStatus(getString(R.string.status_thinking));

        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder reply = new StringBuilder();
                final long startMs = System.currentTimeMillis();

                int count = engine.nativeGenerate(
                        prompt,
                        maxTokens,
                        temperature,
                        0.9f,
                        40,
                        1.1f,
                        new LlamaEngine.TokenCallback() {
                            @Override
                            public void onToken(String token) {
                                reply.append(token);
                                final String current = reply.toString();
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        assistantMsg.text = current;
                                        adapter.notifyDataSetChanged();
                                        scrollToBottom();
                                    }
                                });
                            }
                        }
                );

                final long elapsedSec = Math.max(1L, (System.currentTimeMillis() - startMs) / 1000L);
                isGenerating = false;

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (assistantMsg.text.trim().length() == 0) {
                            assistantMsg.text = getString(R.string.empty_reply);
                            adapter.notifyDataSetChanged();
                        }
                    }
                });

                if (count >= 0) {
                    double tps = (double) count / (double) elapsedSec;
                    setStatus(String.format("OFFLINE READY • %d tokens (%.1f tok/s)", count, tps));
                } else {
                    setStatus(getString(R.string.error_generate_failed));
                }
                updateButtons();
            }
        }).start();
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        }
    }

    private void showSettingsDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null);
        final EditText etSystemPrompt = view.findViewById(R.id.etSystemPrompt);
        final EditText etMaxTokens = view.findViewById(R.id.etMaxTokens);
        final EditText etTemp = view.findViewById(R.id.etTemperature);
        final EditText etCtx = view.findViewById(R.id.etCtxSize);
        TextView tvModelInfo = view.findViewById(R.id.tvModelInfo);
        Button btnImport = view.findViewById(R.id.btnImportModel);

        etSystemPrompt.setText(systemPrompt);
        etMaxTokens.setText(String.valueOf(maxTokens));
        etTemp.setText(String.valueOf(temperature));
        etCtx.setText(String.valueOf(ctxSize));

        String desc = engine.nativeIsLoaded() ? engine.nativeGetModelDescription() : "Not loaded";
        tvModelInfo.setText("Active: " + activeModelName + "\nEngine: " + desc);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_title)
                .setView(view)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        systemPrompt = etSystemPrompt.getText().toString().trim();
                        if (systemPrompt.length() == 0) {
                            systemPrompt = DEFAULT_SYSTEM_PROMPT;
                        }
                        int oldCtx = ctxSize;
                        try {
                            maxTokens = Math.max(32, Math.min(2048,
                                    Integer.parseInt(etMaxTokens.getText().toString().trim())));
                        } catch (Exception ignored) { }
                        try {
                            temperature = Math.max(0.0f, Math.min(2.0f,
                                    Float.parseFloat(etTemp.getText().toString().trim())));
                        } catch (Exception ignored) { }
                        try {
                            ctxSize = Math.max(256, Math.min(4096,
                                    Integer.parseInt(etCtx.getText().toString().trim())));
                        } catch (Exception ignored) { }

                        prefs.edit()
                                .putString(KEY_SYSTEM_PROMPT, systemPrompt)
                                .putInt(KEY_MAX_TOKENS, maxTokens)
                                .putFloat(KEY_TEMPERATURE, temperature)
                                .putInt(KEY_CTX_SIZE, ctxSize)
                                .apply();

                        if (ctxSize != oldCtx) {
                            initializeEngineAndModel();
                        } else {
                            Toast.makeText(MainActivity.this, R.string.saved, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();

        btnImport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                pickCustomModel();
            }
        });

        dialog.show();
    }

    private void pickCustomModel() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(
                    Intent.createChooser(intent, getString(R.string.import_model_title)),
                    REQUEST_PICK_GGUF
            );
        } catch (Exception e) {
            Toast.makeText(this, R.string.error_no_file_picker, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_GGUF && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                importModelFromUri(uri);
            }
        }
    }

    private String queryFileName(Uri uri) {
        String name = "custom_model.gguf";
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    name = cursor.getString(idx);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return name;
    }

    private void importModelFromUri(final Uri uri) {
        isLoading = true;
        updateButtons();
        setStatus(getString(R.string.status_importing));

        new Thread(new Runnable() {
            @Override
            public void run() {
                String name = queryFileName(uri);
                File dest = new File(getFilesDir(), "imported_model.gguf");
                try {
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) {
                        throw new Exception("Cannot open file");
                    }
                    OutputStream out = new FileOutputStream(dest);
                    byte[] buf = new byte[64 * 1024];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                    out.flush();
                    out.close();
                    in.close();

                    activeModelPath = dest.getAbsolutePath();
                    activeModelName = name;
                    prefs.edit()
                            .putString(KEY_MODEL_PATH, activeModelPath)
                            .putString(KEY_MODEL_NAME, activeModelName)
                            .apply();

                    isLoading = false;
                    initializeEngineAndModel();
                } catch (Exception e) {
                    isLoading = false;
                    setStatus(getString(R.string.error_import_failed));
                    updateButtons();
                }
            }
        }).start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) {
            engine.nativeStop();
            engine.nativeUnload();
        }
    }
}
