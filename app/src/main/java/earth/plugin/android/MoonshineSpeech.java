package earth.plugin.android;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.*;
import java.util.Locale;

/** Owned by one voice session. Native access is serialized by its capture worker. */
final class MoonshineSpeech {
    private static final String DIR = "moonshine-en/";
    private OfflineRecognizer recognizer;

    static boolean supports(Locale language) {
        return "en".equals(language.getLanguage());
    }

    String transcribe(AssetManager assets, SpeechAudio audio) {
        if (recognizer == null) {
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            OfflineModelConfig model = config.getModelConfig();
            model.setNumThreads(4);
            model.setTokens(DIR + "tokens.txt");
            OfflineMoonshineModelConfig moonshine = model.getMoonshine();
            moonshine.setPreprocessor(DIR + "preprocess.onnx");
            moonshine.setEncoder(DIR + "encode.int8.onnx");
            moonshine.setUncachedDecoder(DIR + "uncached_decode.int8.onnx");
            moonshine.setCachedDecoder(DIR + "cached_decode.int8.onnx");
            recognizer = new OfflineRecognizer(assets, config);
        }
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(audio.normalized(), SpeechAudio.RATE);
            recognizer.decode(stream);
            return recognizer.getResult(stream).getText().trim();
        } finally {
            stream.release();
        }
    }

    void release() {
        if (recognizer != null) {
            recognizer.release();
            recognizer = null;
        }
    }
}
