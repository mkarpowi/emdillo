package io.github.mkarpowi.mdink;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextLanguage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The device's own ears and mouth. It listens to one phrase, and only when the page has asked for it. All on the main thread. */
final class Voice {
    static final int ASK = 9;
    private final Activity a; private final Core.Out out; private final Core core;
    private final Account account;
    private SpeechRecognizer ears;
    private Ears listening;
    private boolean running, closed, asking;
    private TextToSpeech mouth;
    private int hearing, saying;  // the number of the turn; 0: none
    private String tongue = "", owner = "";
    private Runnable first, asked;  // these wait until the mouth is ready: what to say, and which voices there are
    private int mouths, goes;  // the number of the mouth, and of the attempt to speak: later news of an older one does not count
    private String away;  // the language whose voices are being looked after in Android's settings
    private boolean begun, able;  // the mouth has answered; and it can speak

    Voice(Activity a, Core.Out out, Core core, Account account) { this.a = a; this.out = out; this.core = core; this.account = account; }

    boolean can() { return SpeechRecognizer.isRecognitionAvailable(a); }

    // ---- listening

    private boolean allowed() {
        return running && Voices.mayListen(core, owner, account.history());
    }

    void listen(String lang, int n, String session) {
        if (!running) return;
        if (hearing != 0) deaf();
        hearing = n; tongue = lang; owner = session;
        if (!allowed()) { heard(null, "Voice is off"); return; }
        if (asking) return;
        try {
            if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                asking = true;
                a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK);
                return;
            }
            if (ears == null) ears = SpeechRecognizer.createSpeechRecognizer(a);
            listening = new Ears();
            ears.setRecognitionListener(listening);
            ears.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true));
        } catch (RuntimeException e) {
            asking = false;
            retire();
            heard(null, "The microphone is not available");
        }
    }

    void asked(boolean yes) {
        if (!asking) return;
        asking = false;
        int n = hearing;
        hearing = 0;
        if (!running || n == 0) return;
        if (yes) { listen(tongue, n, owner); return; }
        out.event("ear", Json.of("n", n, "end", true, "no", true, "why", "Emdillo may not use the microphone. You can allow it in Android's settings"));  // no: it is not to be tried again by itself
    }

    // A cancelled recognizer can still deliver callbacks. Never reuse it for another phrase.
    private void retire() {
        listening = null;
        SpeechRecognizer old = ears;
        ears = null;
        if (old != null) {
            try { old.cancel(); } catch (RuntimeException e) { /* the service may already have gone */ }
            try { old.destroy(); } catch (RuntimeException e) { /* its callbacks are invalid either way */ }
        }
    }

    void deaf() { hearing = 0; retire(); }

    private void heard(String got, String why) {
        int n = hearing;
        // A terminal timeout can otherwise send an earlier partial result from the page.
        if (n != 0 && !allowed()) { got = null; why = "Voice is off"; }
        listening = null;
        hearing = 0;
        if (n != 0) out.event("ear", Json.of("n", n, "got", got, "end", true, "why", why));
    }

    private final class Ears implements RecognitionListener {
        private String best(Bundle b) { List<String> l = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION); return l == null || l.isEmpty() ? "" : l.get(0); }

        @Override public void onPartialResults(Bundle b) {
            if (listening != this || !allowed()) return;
            String s = best(b);
            if (s != null && !s.isEmpty()) out.event("ear", Json.of("n", hearing, "got", s));
        }
        @Override public void onResults(Bundle b) { if (listening == this) heard(best(b), null); }
        @Override public void onError(int e) {
            if (listening != this) return;
            if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) { heard(null, null); return; }  // nobody spoke
            retire();
            heard(null, e == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || e == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ? "This device does not understand speech in this language yet"
                    : e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || e == SpeechRecognizer.ERROR_SERVER ? "The device's speech service cannot be reached"
                    : e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? "Emdillo may not use the microphone. You can allow it in Android's settings" : "The microphone is not available (" + e + ")");
        }
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float f) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int t, Bundle b) { }
    }

    // ---- speaking

    private void wake() {
        if (mouth != null) return;
        final int mine = ++mouths;
        mouth = new TextToSpeech(a, new TextToSpeech.OnInitListener() { @Override public void onInit(final int s) {
            a.runOnUiThread(new Runnable() { @Override public void run() {
                if (mine != mouths) return;
                begun = true;  // without any speech engine this comes before the constructor has returned
                able = s == TextToSpeech.SUCCESS;
                for (Runnable r : new Runnable[]{first, asked}) if (r != null) r.run();
                first = asked = null;
            } });
        } });
    }

    void speak(final String text, final String lang, final int n) {
        if (!running) return;
        if (saying != 0) quiet();
        saying = n;
        wake();
        final int mine = ++goes;
        final TextToSpeech engine = mouth;
        final Runnable go = new Runnable() { @Override public void run() {
            if (mine != goes || engine != mouth) return;
            if (!able || text.isEmpty()) { spoken(n); return; }
            new Thread("tongue") { @Override public void run() {
                final Locale l = guess(text, Locale.forLanguageTag(lang));
                final android.speech.tts.Voice v = chosen(engine, l);
                a.runOnUiThread(new Runnable() { @Override public void run() { if (mine == goes) say(text, 0, l, v, n); } });
            } }.start();
        } };
        if (begun) go.run(); else first = go;
    }

    /** A text is read in its own language, whichever one is being spoken. */
    private Locale guess(String text, Locale l) {
        try {
            TextLanguage t = a.getSystemService(TextClassificationManager.class).getTextClassifier().detectLanguage(new TextLanguage.Request.Builder(text.length() > 1000 ? text.substring(0, 1000) : text).build());
            if (t.getLocaleHypothesisCount() > 0 && t.getConfidenceScore(t.getLocale(0)) > .6f && !t.getLocale(0).getLanguage().equals(l.getLanguage()) && !t.getLocale(0).getLanguage().equals("und")) return t.getLocale(0).toLocale();
        } catch (RuntimeException e) { /* then as it was asked for */ }
        return l;
    }

    /** Which voices can read this language? The answer comes as an event. */
    void voices(final String lang) {
        if (!running) return;
        wake();
        final TextToSpeech engine = mouth;
        final Runnable go = new Runnable() { @Override public void run() {
            if (!running || engine != mouth) return;
            if (!able) { out.event("voices", Json.of("lang", lang, "all", Json.raw("[]"))); return; }
            new Thread("voices") { @Override public void run() {
                List<Voices.One> l = new ArrayList<>();
                for (android.speech.tts.Voice v : all(engine)) l.add(new Voices.One(v.getName(), v.getLocale(), v.getQuality(), v.isNetworkConnectionRequired()));
                final String choices = Json.of("lang", lang, "all", Json.raw(Voices.list(l, Locale.forLanguageTag(lang))));
                a.runOnUiThread(new Runnable() { @Override public void run() { if (engine == mouth) out.event("voices", choices); } });
            } }.start();
        } };
        if (begun) go.run(); else asked = go;
    }

    /** Those that are on the device, or need nothing but the internet. */
    private static List<android.speech.tts.Voice> all(TextToSpeech m) {
        List<android.speech.tts.Voice> l = new ArrayList<>();
        try {
            Set<android.speech.tts.Voice> s = m.getVoices();
            if (s != null) for (android.speech.tts.Voice v : s) if (v != null && (v.getFeatures() == null || !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) l.add(v);
        } catch (RuntimeException e) { /* an engine that cannot say: then there is only its usual voice */ }
        return l;
    }

    /** The voice that was chosen for this language, if it is still there. */
    private android.speech.tts.Voice chosen(TextToSpeech m, Locale l) {
        String code = core.get("talk.read." + l.getLanguage());
        if (!code.isEmpty()) for (android.speech.tts.Voice v : all(m)) if (v.getName().equals(code)) return v;
        return null;
    }

    /** Android's own page for voices: other engines, and more voices to download. */
    void more(String lang) {
        if (!running) return;
        try { away = lang; a.startActivity(new Intent("com.android.settings.TTS_SETTINGS")); }
        catch (ActivityNotFoundException | SecurityException e) { away = null; out.event("problem", Json.quote("Open Android's settings and search for text-to-speech")); }
    }

    /** Emdillo is in front again. If the voices were being looked after, the engine may be another one now. */
    void back() {
        if (closed) return;
        running = true;
        if (away == null) return;
        String l = away;
        away = null;
        hold();
        voices(l);
    }

    private void hold() {
        mouths++; goes++; saying = 0;
        if (mouth != null) mouth.shutdown();
        mouth = null; first = asked = null; begun = able = false;
    }

    private void say(String text, int from, Locale l, android.speech.tts.Voice v, int n) {
        if (saying != n || mouth == null) return;
        boolean chosen = v != null && mouth.setVoice(v) == TextToSpeech.SUCCESS;
        if (!chosen && mouth.setLanguage(l) < TextToSpeech.LANG_AVAILABLE) { spoken(n); return; }
        chunk(text, from, l, chosen, n);
    }

    /** Keep one utterance in flight, so even a long note can be interrupted immediately. */
    private void chunk(final String text, final int from, final Locale l, final boolean chosen, final int n) {
        final int to = Voices.until(text, from), mine = ++goes;
        final String own = String.valueOf(mine);
        UtteranceProgressListener listener = new UtteranceProgressListener() {
            private void end(String id, final boolean bad) {
                if (!own.equals(id)) return;
                a.runOnUiThread(new Runnable() { @Override public void run() {
                    if (mine != goes || saying != n) return;
                    if (bad && chosen) say(text, from, l, null, n);  // retry just the unread text with the usual voice
                    else if (!bad && to < text.length()) chunk(text, to, l, chosen, n);
                    else spoken(n);
                } });
            }
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { end(id, false); }
            @Override public void onError(String id) { end(id, true); }
        };
        mouth.setOnUtteranceProgressListener(listener);
        if (mouth.speak(text.substring(from, to), TextToSpeech.QUEUE_ADD, null, own) != TextToSpeech.SUCCESS) listener.onError(own);
    }

    private void spoken(int n) {
        if (saying != n || n == 0) return;
        saying = 0;
        mouth.setOnUtteranceProgressListener(null);
        out.event("spoke", Json.of("n", n));
    }

    void quiet() {
        goes++; saying = 0; first = null;
        if (mouth != null && able) { mouth.setOnUtteranceProgressListener(null); mouth.stop(); }
    }

    void stop() { running = false; deaf(); quiet(); }

    void close() {
        closed = true;
        stop();
        hold();
    }
}
