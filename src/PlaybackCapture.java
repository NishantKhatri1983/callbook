package local.teamsnote;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;

import java.lang.reflect.Method;

/**
 * Captures app playback via AudioPolicy/AudioFlinger, preserving normal
 * rendering to the active output (headphones, Bluetooth, speaker).
 *
 * Only the selected calling UID and voice communication usage are allowed.
 */
@SuppressLint({"PrivateApi", "DiscardV8", "BlockedPrivateApi"})
final class PlaybackCapture {
    static final int SAMPLE_RATE = 16000;
    static final int CHANNEL_MASK = AudioFormat.CHANNEL_IN_MONO;
    static final int ENCODING = AudioFormat.ENCODING_PCM_16BIT;

    private Class<?> audioPolicyClass;
    private Object audioPolicy;
    private AudioRecord recorder;

    static PlaybackCapture start(int uid) throws Exception {
        PlaybackCapture capture = new PlaybackCapture();
        try { capture.open(uid); } catch (Exception e) { capture.stop(); throw e; }
        return capture;
    }

    private void open(int uid) throws Exception {
        Class<?> mixingRuleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> mixingRuleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object ruleBuilder = mixingRuleBuilderClass.getConstructor().newInstance();

        int mixRolePlayers = mixingRuleClass.getField("MIX_ROLE_PLAYERS").getInt(null);
        mixingRuleBuilderClass.getMethod("setTargetMixRole", int.class)
                .invoke(ruleBuilder, mixRolePlayers);

        int[] usages = new int[] {
                AudioAttributes.USAGE_VOICE_COMMUNICATION
        };
        int ruleMatchUsage = mixingRuleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        Method addMixRule = mixingRuleBuilderClass.getMethod("addMixRule", int.class, Object.class);
        for (int usage : usages) {
            AudioAttributes attrs = new AudioAttributes.Builder().setUsage(usage).build();
            addMixRule.invoke(ruleBuilder, ruleMatchUsage, attrs);
        }

        if (uid < 10000) throw new IllegalArgumentException("Invalid app");
        addMixRule.invoke(ruleBuilder, mixingRuleClass.getField("RULE_MATCH_UID").getInt(null), uid);
        mixingRuleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class)
                .invoke(ruleBuilder, true);

        // Capture apps that only allow capture by system/privileged components.
        try {
            mixingRuleBuilderClass.getMethod("allowPrivilegedPlaybackCapture", boolean.class)
                    .invoke(ruleBuilder, true);
        } catch (NoSuchMethodException ignored) {
        }

        Object mixingRule = mixingRuleBuilderClass.getMethod("build").invoke(ruleBuilder);

        Class<?> audioMixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> audioMixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mixBuilder = audioMixBuilderClass.getConstructor(mixingRuleClass).newInstance(mixingRule);

        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(ENCODING)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_MASK)
                .build();
        audioMixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format);

        int loopbackRender = audioMixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null);
        audioMixBuilderClass.getMethod("setRouteFlags", int.class).invoke(mixBuilder, loopbackRender);

        Object audioMix = audioMixBuilderClass.getMethod("build").invoke(mixBuilder);

        audioPolicyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> audioPolicyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object policyBuilder = audioPolicyBuilderClass.getConstructor(android.content.Context.class)
                .newInstance(FakeContext.get());
        audioPolicyBuilderClass.getMethod("addMix", audioMixClass).invoke(policyBuilder, audioMix);
        audioPolicy = audioPolicyBuilderClass.getMethod("build").invoke(policyBuilder);

        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", audioPolicyClass);
        register.setAccessible(true);
        int result = (Integer) register.invoke(null, audioPolicy);
        if (result != 0) {
            throw new IllegalStateException("registerAudioPolicyStatic returned " + result);
        }

        recorder = (AudioRecord) audioPolicyClass.getMethod("createAudioRecordSink", audioMixClass)
                .invoke(audioPolicy, audioMix);
        if (recorder == null) {
            throw new IllegalStateException("createAudioRecordSink returned null");
        }
        recorder.startRecording();
        if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            throw new IllegalStateException("AudioRecord did not enter recording state: " + recorder.getRecordingState());
        }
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
            if (recorder != null) {
                recorder.stop();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (recorder != null) {
                recorder.release();
            }
        } catch (Throwable ignored) {
        }
        recorder = null;

        if (audioPolicy != null) {
            try {
                Method unregister = AudioManager.class.getDeclaredMethod(
                        "unregisterAudioPolicyAsyncStatic", audioPolicyClass);
                unregister.setAccessible(true);
                unregister.invoke(null, audioPolicy);
            } catch (Throwable ignored) {
            }
            audioPolicy = null;
        }
    }
}
