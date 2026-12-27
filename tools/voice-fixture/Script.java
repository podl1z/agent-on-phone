package dev.phone.agent.fixture.voice;

import android.content.*;
import android.os.*;
import android.speech.*;
import android.speech.tts.*;
import android.media.AudioFormat;
import java.util.ArrayList;
import java.util.Collections;

// Only on a dedicated AVD. No microphone input, real synthesis or user content.
public final class Script extends BroadcastReceiver {
    static String mode = "";
    static int turn;
    static volatile boolean speaking;

    @Override public void onReceive(Context ctx, Intent intent) {
        turn = 0;
        mode = intent.getStringExtra("mode");
        if (mode == null) mode = "";
    }

    static Bundle words(String text) {
        Bundle result = new Bundle();
        result.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,
            new ArrayList<>(Collections.singletonList(text)));
        return result;
    }

    public static final class Listener extends RecognitionService {
        final Handler handler = new Handler(Looper.getMainLooper());
        @Override public void onStartListening(Intent intent, Callback client) {
            try {
                if (speaking || !"ru-RU".equals(intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))) {
                    client.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY);
                    return;
                }
                client.readyForSpeech(new Bundle());
                if (mode.equals("hold")) return;
                if (mode.equals("silent")) {
                    client.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                    return;
                }
                if (mode.isEmpty()) {
                    client.error(SpeechRecognizer.ERROR_NO_MATCH);
                    return;
                }
                int index = turn++;
                String line;
                if (mode.equals("apps")) line = index == 0 ? "Открой приложение" : "телегу";
                else if (mode.equals("controls")) line = index == 0 ? "Пауза" : "Стоп";
                else line = index == 0 ? "Поставь таймер" : "Пауза";
                client.beginningOfSpeech();
                client.rmsChanged(8f);
                client.partialResults(words(line.split(" ")[0]));
                handler.postDelayed(() -> {
                    try {
                        client.endOfSpeech();
                        client.results(words(line));
                    } catch (RemoteException ignored) {}
                }, 1450);
            } catch (RemoteException ignored) {}
        }
        @Override public void onCancel(Callback c) { handler.removeCallbacksAndMessages(null); }
        @Override public void onStopListening(Callback c) { onCancel(c); }
    }

    public static final class Speaker extends TextToSpeechService {
        volatile boolean stopped;
        @Override protected String[] onGetLanguage() { return new String[]{"rus","RUS",""}; }
        @Override protected int onIsLanguageAvailable(String l, String c, String v) {
            return "rus".equals(l) ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
        }
        @Override protected int onLoadLanguage(String l,String c,String v) {
            return onIsLanguageAvailable(l,c,v);
        }
        @Override protected void onStop() { stopped = true; speaking = false; }
        @Override protected void onSynthesizeText(SynthesisRequest r, SynthesisCallback c) {
            if (mode.equals("broken")) { c.error(); c.done(); return; }
            stopped = false;
            speaking = true;
            try {
                c.start(16000,AudioFormat.ENCODING_PCM_16BIT,1);
                byte[] silence = new byte[640];
                int frames = mode.equals("interrupt") ? 400 : 100;
                for(int i = 0; i < frames && !stopped; i++) {
                    if (c.audioAvailable(silence,0,silence.length) != TextToSpeech.SUCCESS) break;
                    SystemClock.sleep(20);
                }
            } finally {
                speaking = false;
                c.done();
            }
        }
    }
}
