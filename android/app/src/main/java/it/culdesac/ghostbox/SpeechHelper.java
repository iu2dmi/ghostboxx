package it.culdesac.ghostbox;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/** Riconoscimento vocale del telefono, riavviato di continuo per trascrivere le domande. */
class SpeechHelper {

    interface Sink {
        void text(String text, boolean isFinal);

        void state(String state, String message);
    }

    private final Activity act;
    private final Sink sink;
    private final Handler h = new Handler(Looper.getMainLooper());
    private SpeechRecognizer rec;
    private Intent intent;
    private boolean on = false;
    private int errors = 0;

    SpeechHelper(Activity act, Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    void start() {
        h.post(new Runnable() {
            @Override
            public void run() {
                if (on) return;
                if (!SpeechRecognizer.isRecognitionAvailable(act)) {
                    sink.state("off", "Questo telefono non ha il riconoscimento vocale.");
                    return;
                }
                on = true;
                errors = 0;
                intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT");
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
                intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, act.getPackageName());
                create();
                sink.state("on", "");
                listen();
            }
        });
    }

    void stop() {
        h.post(new Runnable() {
            @Override
            public void run() {
                on = false;
                destroy();
                sink.state("off", "");
            }
        });
    }

    private void fail(String message) {
        on = false;
        destroy();
        sink.state("off", message);
    }

    private void create() {
        destroy();
        rec = SpeechRecognizer.createSpeechRecognizer(act);
        rec.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                pass(partialResults, false);
            }

            @Override
            public void onResults(Bundle results) {
                errors = 0;
                pass(results, true);
                again(250, false);
            }

            @Override
            public void onError(int error) {
                if (!on) return;
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    fail("Serve il permesso del microfono.");
                    return;
                }
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                        || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    fail("L'italiano non è disponibile sul telefono: scaricalo nelle impostazioni vocali di Google.");
                    return;
                }
                errors++;
                if (errors > 12) {
                    fail("Il riconoscimento vocale non risponde: riprova più tardi.");
                    return;
                }
                boolean recreate = error == SpeechRecognizer.ERROR_CLIENT
                        || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY;
                again(recreate ? 1200 : 300, recreate);
            }
        });
    }

    private void pass(Bundle b, boolean fin) {
        if (b == null) return;
        ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (l != null && !l.isEmpty() && l.get(0) != null && !l.get(0).isEmpty()) {
            sink.text(l.get(0), fin);
        }
    }

    private void again(long ms, final boolean recreate) {
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!on) return;
                if (recreate) create();
                listen();
            }
        }, ms);
    }

    private void listen() {
        if (!on) return;
        try {
            if (rec == null) create();
            rec.startListening(intent);
        } catch (Exception e) {
            fail("Non riesco ad avviare il riconoscimento vocale.");
        }
    }

    private void destroy() {
        if (rec != null) {
            try {
                rec.cancel();
                rec.destroy();
            } catch (Exception ignored) {
            }
            rec = null;
        }
    }
}
