package earth.plugin.android;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Captures one bounded utterance after consent, entirely in memory. */
final class SpeechAudio {
    static final int RATE=16000, BLOCK=320, LIMIT=RATE*10;
    static SpeechAudio record(Runnable ready) throws IOException {
        return record(ready, () -> false);
    }
    static SpeechAudio record(Runnable ready, java.util.function.BooleanSupplier stop) throws IOException {
        int buffer=AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if(buffer<=0)throw new IOException("Microphone unavailable.");
        AudioRecord recorder=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,RATE,
            AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(buffer,4096));
        short[] pcm=new short[LIMIT], frame=new short[BLOCK];
        int total=0, lastSpeech=0;
        try {
            recorder.startRecording();
            if(recorder.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Microphone unavailable.");
            ready.run();
            while(total+BLOCK<=LIMIT && !stop.getAsBoolean()){
                if(Thread.currentThread().isInterrupted())throw new IOException("Recording cancelled.");
                int n=recorder.read(frame,0,BLOCK);
                if(n<=0)throw new IOException("Microphone unavailable.");
                System.arraycopy(frame,0,pcm,total,n);
                long power=0;
                for(int i=0;i<n;i++)power+=(long)frame[i]*frame[i];
                total+=n;
                // Ignore the listening cue in the first quarter second.
                if(total>RATE/4 && power>n*220L*220L)lastSpeech=total;
                if(lastSpeech>0 && total-lastSpeech>=RATE)break;
                if(lastSpeech==0 && total>=RATE*4)throw new IOException("No speech heard.");
            }
        } finally { recorder.release(); }
        if(lastSpeech==0)throw new IOException("No speech heard.");
        return new SpeechAudio(pcm, total);
    }
    private final short[] pcm;
    private final int total;
    private SpeechAudio(short[] pcm, int total) { this.pcm=pcm; this.total=total; }
    float[] normalized() {
        float[] samples=new float[total];
        for(int i=0;i<total;i++) samples[i]=pcm[i]/32768f;
        return samples;
    }
    byte[] wav() {
        int bytes=total*2;
        ByteBuffer wav=ByteBuffer.allocate(44+bytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.putInt(0x46464952).putInt(36+bytes).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        wav.putShort((short)1).putShort((short)1).putInt(RATE).putInt(RATE*2).putShort((short)2).putShort((short)16);
        wav.putInt(0x61746164).putInt(bytes);wav.asShortBuffer().put(pcm,0,total);
        return wav.array();
    }
}
