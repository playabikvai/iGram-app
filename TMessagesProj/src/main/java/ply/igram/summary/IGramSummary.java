/*
 * iGram — chat summary, made on the phone by Gemini Nano (ML Kit GenAI Summarization through Android AICore).
 * Free, unlimited and offline, nothing leaves the device; only phones whose AICore ships Gemini Nano support it
 * (checked at runtime with checkFeatureStatus; everyone else gets a clear "not supported on this phone").
 * The API reads and writes English, Japanese and Korean only; the summary is asked for in English.
 * GPL-3.0 (see LICENSE).
 *
 * Input: the last loaded messages of the open chat with text (newest MAX_MESSAGES), as "name: text" lines, oldest
 * first (the API's CONVERSATION format); long input is truncated by the API itself. Work runs on its own thread.
 * The result is shown in a GlassSheet, notices in a GlassAlert, errors in a NeoToast (Liquidum glass).
 */
package ply.igram.summary;

import android.app.Activity;
import android.os.Build;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class IGramSummary {

    private static final int MAX_MESSAGES = 80;
    private static final int MAX_CHARS = 12000;
    private static final int MIN_CHARS = 40;

    private static volatile boolean running;
    private static final AtomicInteger activeRequestId = new AtomicInteger(0);

    private IGramSummary() {
    }

    /** Header ⋮ "Summarize chat". messages: ChatActivity.messages (newest first). */
    public static void show(BaseFragment fragment, ArrayList<MessageObject> messages) {
        final Activity activity = fragment != null ? fragment.getParentActivity() : null;
        if (activity == null || running) {
            return;
        }
        if (Build.VERSION.SDK_INT < 26) {
            info(fragment, LocaleController.getString(R.string.IG_SummaryUnsupported));
            return;
        }
        final String conversation = buildConversation(fragment.getCurrentAccount(), messages);
        if (conversation.length() < MIN_CHARS) {
            info(fragment, LocaleController.getString(R.string.IG_SummaryTooShort));
            return;
        }
        final int requestId = activeRequestId.incrementAndGet();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicReference<Future<?>> activeFuture = new AtomicReference<>(null);
        final AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progress.setCanCancel(true);
        running = true;
        final Thread worker = new Thread(() -> {
            final Result result = summarize(conversation, cancelled, activeFuture);
            AndroidUtilities.runOnUIThread(() -> {
                if (requestId == activeRequestId.get()) {
                    running = false;
                }
                if (cancelled.get() || requestId != activeRequestId.get()) {
                    return;
                }
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (fragment.getParentActivity() == null) {
                    return;
                }
                if (result.summary != null) {
                    showResult(fragment, result.summary);
                } else if (result.error != null) {
                    info(fragment, result.error);
                }
            });
        }, "iGramSummary");
        progress.setOnCancelListener(dialog -> {
            if (cancelled.compareAndSet(false, true)) {
                if (requestId == activeRequestId.get()) {
                    running = false;
                }
                final Future<?> f = activeFuture.getAndSet(null);
                if (f != null) {
                    try {
                        f.cancel(true);
                    } catch (Throwable ignore) {
                    }
                }
                try {
                    worker.interrupt();
                } catch (Throwable ignore) {
                }
            }
        });
        try {
            progress.show();
        } catch (Throwable ignore) {
        }
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
    }

    private static final class Result {
        String summary;
        String error;
    }

    /** Runs on the worker thread. Every ML Kit class is touched only here, so a missing/unsupported AICore can't crash the chat. */
    private static Result summarize(String text, AtomicBoolean cancelled, AtomicReference<Future<?>> activeFuture) {
        final Result r = new Result();
        if (cancelled.get()) {
            return r;
        }
        if (!hasAiCore()) {
            r.error = LocaleController.getString(R.string.IG_SummaryUnsupported);
            return r;
        }
        com.google.mlkit.genai.summarization.Summarizer summarizer = null;
        try {
            final com.google.mlkit.genai.summarization.SummarizerOptions options =
                    com.google.mlkit.genai.summarization.SummarizerOptions.builder(ApplicationLoader.applicationContext)
                            .setInputType(com.google.mlkit.genai.summarization.SummarizerOptions.InputType.CONVERSATION)
                            .setOutputType(com.google.mlkit.genai.summarization.SummarizerOptions.OutputType.THREE_BULLETS)
                            .setLanguage(com.google.mlkit.genai.summarization.SummarizerOptions.Language.ENGLISH)
                            .setLongInputAutoTruncationEnabled(true)
                            .build();
            summarizer = com.google.mlkit.genai.summarization.Summarization.getClient(options);
            if (cancelled.get()) {
                return r;
            }
            final Future<?> statusFuture = summarizer.checkFeatureStatus();
            activeFuture.set(statusFuture);
            if (cancelled.get()) {
                statusFuture.cancel(true);
                return r;
            }
            final Object statusValue = statusFuture.get();
            final int status = statusValue instanceof Integer ? (Integer) statusValue : com.google.mlkit.genai.common.FeatureStatus.UNAVAILABLE;
            if (cancelled.get()) {
                return r;
            }
            if (status == com.google.mlkit.genai.common.FeatureStatus.UNAVAILABLE) {
                r.error = LocaleController.getString(R.string.IG_SummaryUnsupported);
                return r;
            }
            if (status == com.google.mlkit.genai.common.FeatureStatus.DOWNLOADABLE) {
                // first use: AICore fetches the summarization adapter (and Gemini Nano if it isn't there yet)
                AndroidUtilities.runOnUIThread(() -> {
                    if (!cancelled.get()) {
                        toastLong(LocaleController.getString(R.string.IG_SummaryDownloading));
                    }
                });
                final Future<?> dlFuture = summarizer.downloadFeature(new com.google.mlkit.genai.common.DownloadCallback() {
                    @Override
                    public void onDownloadStarted(long bytesToDownload) {
                    }

                    @Override
                    public void onDownloadProgress(long totalBytesDownloaded) {
                    }

                    @Override
                    public void onDownloadCompleted() {
                    }

                    @Override
                    public void onDownloadFailed(com.google.mlkit.genai.common.GenAiException e) {
                    }
                });
                activeFuture.set(dlFuture);
                if (cancelled.get()) {
                    dlFuture.cancel(true);
                    return r;
                }
                dlFuture.get();
            }
            if (cancelled.get()) {
                return r;
            }
            // DOWNLOADING / AVAILABLE: inference waits for a running download by itself
            final com.google.mlkit.genai.summarization.SummarizationRequest request =
                    com.google.mlkit.genai.summarization.SummarizationRequest.builder(text).build();
            final Future<?> infFuture = summarizer.runInference(request);
            activeFuture.set(infFuture);
            if (cancelled.get()) {
                infFuture.cancel(true);
                return r;
            }
            final Object inference = infFuture.get();
            if (cancelled.get()) {
                return r;
            }
            final String summary = inference instanceof com.google.mlkit.genai.summarization.SummarizationResult
                    ? ((com.google.mlkit.genai.summarization.SummarizationResult) inference).getSummary() : null;
            if (TextUtils.isEmpty(summary)) {
                r.error = LocaleController.getString(R.string.IG_SummaryFailed);
            } else {
                r.summary = summary.trim();
            }
        } catch (CancellationException | InterruptedException e) {
            // User canceled the spinner; return empty result without showing an error dialog.
        } catch (Throwable e) {
            if (!cancelled.get()) {
                // NoClassDefFoundError / AICore binding / feature-not-found all end here
                FileLog.e(e);
                r.error = isUnsupported(e) ? LocaleController.getString(R.string.IG_SummaryUnsupported) : LocaleController.getString(R.string.IG_SummaryFailed);
            }
        } finally {
            activeFuture.set(null);
            if (summarizer != null) {
                try {
                    summarizer.close();
                } catch (Throwable ignore) {
                }
            }
        }
        return r;
    }

    /** Gemini Nano lives in the AICore system app; without it there is nothing to ask. */
    private static boolean hasAiCore() {
        try {
            ApplicationLoader.applicationContext.getPackageManager().getPackageInfo("com.google.android.aicore", 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean isUnsupported(Throwable e) {
        Throwable t = e;
        for (int i = 0; t != null && i < 6; i++, t = t.getCause()) {
            if (t instanceof LinkageError) {
                return true;
            }
            if (t instanceof com.google.mlkit.genai.common.GenAiException) {
                final int code = ((com.google.mlkit.genai.common.GenAiException) t).getErrorCode();
                return code == com.google.mlkit.genai.common.GenAiException.ErrorCode.NOT_AVAILABLE
                        || code == com.google.mlkit.genai.common.GenAiException.ErrorCode.AICORE_INCOMPATIBLE
                        || code == com.google.mlkit.genai.common.GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE;
            }
        }
        return false;
    }

    private static String buildConversation(int account, ArrayList<MessageObject> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        final MessagesController mc = MessagesController.getInstance(account);
        final ArrayList<String> lines = new ArrayList<>();
        int chars = 0;
        for (int i = 0; i < messages.size() && lines.size() < MAX_MESSAGES && chars < MAX_CHARS; i++) {
            final MessageObject mo = messages.get(i);
            if (mo == null || mo.messageOwner == null || mo.getId() == 0 || mo.messageOwner instanceof TLRPC.TL_messageService) {
                continue;
            }
            final String text = mo.messageOwner.message;
            if (TextUtils.isEmpty(text) || TextUtils.isEmpty(text.trim())) {
                continue;
            }
            final String line = senderName(mc, mo) + ": " + text.replace('\n', ' ').trim();
            lines.add(line);
            chars += line.length() + 1;
        }
        final StringBuilder sb = new StringBuilder(chars + 16);
        for (int i = lines.size() - 1; i >= 0; i--) { // oldest first
            sb.append(lines.get(i)).append('\n');
        }
        return sb.toString();
    }

    private static String senderName(MessagesController mc, MessageObject mo) {
        try {
            if (mo.isOutOwner()) {
                return LocaleController.getString(R.string.IG_SummaryMe);
            }
            final long from = mo.getFromChatId();
            if (DialogObject.isUserDialog(from)) {
                final TLRPC.User user = mc.getUser(from);
                if (user != null) {
                    final String name = UserObject.getFirstName(user);
                    if (!TextUtils.isEmpty(name)) {
                        return name;
                    }
                }
            } else {
                final TLRPC.Chat chat = mc.getChat(-from);
                if (chat != null && !TextUtils.isEmpty(chat.title)) {
                    return chat.title;
                }
            }
        } catch (Throwable ignore) {
        }
        return "?";
    }

    private static void showResult(BaseFragment fragment, String summary) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final org.telegram.ui.Components.liquidum.GlassSheet sheet =
                new org.telegram.ui.Components.liquidum.GlassSheet(fragment.getParentActivity(), fragment.getResourceProvider());
        sheet.setTitle(LocaleController.getString(R.string.IG_Summary));
        sheet.setMessage(summary + "\n\n" + LocaleController.getString(R.string.IG_SummaryFooter));
        sheet.addAction(LocaleController.getString(R.string.Copy), false, false, () -> AndroidUtilities.addToClipboard(summary));
        sheet.addAction(LocaleController.getString(R.string.OK), true, false, null);
        fragment.showDialog(sheet);
    }

    private static void info(BaseFragment fragment, String text) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        // a GlassAlert: every message AlertDialog is one
        final AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider());
        builder.setTitle(LocaleController.getString(R.string.IG_Summary));
        builder.setMessage(text);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
        fragment.showDialog(builder.create());
    }

    private static void toastLong(String text) {
        try {
            org.telegram.ui.Components.liquidum.NeoToast.show(text, 0, org.telegram.ui.Components.liquidum.NeoToast.LENGTH_LONG);
        } catch (Throwable ignore) {
        }
    }
}
