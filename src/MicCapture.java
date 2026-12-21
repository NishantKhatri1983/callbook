package local.teamsnote;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

/**
 * Captures the phone-side microphone as forked by the shell UID.
 * privacySensitive(false) is important: it prevents this capture from
 * silencing Teams' own microphone capture while the meeting is active.
 */
final class MicCapture {
    private final AudioRecord recorder;
    private final String sourceName;

    private MicCapture(AudioRecord recorder, String sourceName) {
        this.recorder = recorder;
        this.sourceName = sourceName;
    }

    static MicCapture start() throws Exception {
        Exception first = null;
        int[] sources = new int[] {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC
        };
        String[] names = new String[] {"VOICE_COMMUNICATION", "MIC"};
        for (int i = 0; i < sources.length; i++) {
            try {
                MicCapture capture = open(sources[i], names[i]);
                return capture;
            } catch (Exception e) {
                first = e;
                System.err.println("mic source " + names[i] + " failed: " + e);
            }
        }
        throw first != null ? first : new IllegalStateException("no microphone source available");
    }

    private static MicCapture open(int source, String name) throws Exception {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(PlaybackCapture.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        int minBuffer = AudioRecord.getMinBufferSize(
                PlaybackCapture.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord record = new AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(minBuffer * 4, 12800))
                .setContext(FakeContext.get())
                .setPrivacySensitive(false)
                .build();
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            throw new IllegalStateException("AudioRecord not initialized for " + name + " state=" + record.getState());
        }
        record.startRecording();
        if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            record.release();
            throw new IllegalStateException("AudioRecord not recording for " + name + " state=" + record.getRecordingState());
        }
        return new MicCapture(record, name);
    }

    String sourceName() {
        return sourceName;
    }

    int read(byte[] buffer) {
        return recorder.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
    }

    boolean isSilenced() {
        try {
            return recorder.getActiveRecordingConfiguration() != null
                    && recorder.getActiveRecordingConfiguration().isClientSilenced();
        } catch (Throwable t) {
            return false;
        }
    }

    void stop() {
        try {
            recorder.stop();
        } catch (Throwable ignored) {
        }
        try {
            recorder.release();
        } catch (Throwable ignored) {
        }
    }
}
