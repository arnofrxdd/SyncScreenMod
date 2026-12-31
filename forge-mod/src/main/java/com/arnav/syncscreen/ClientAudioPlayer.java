package com.arnav.syncscreen;

import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL10;

import java.nio.ByteBuffer;

public class ClientAudioPlayer {
    private static int sourceId = -1;
    private static final int MAX_QUEUED = 16;

    public static synchronized void init() {
        if (sourceId != -1) return;
        try {
            sourceId = AL10.alGenSources();
            AL10.alSourcef(sourceId, AL10.AL_GAIN, 0.85f);
            AL10.alSourcei(sourceId, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSource3f(sourceId, AL10.AL_POSITION, 0f, 0f, 0f);
        } catch (Exception e) {
            sourceId = -1;
        }
    }

    public static synchronized void enqueuePcm(byte[] pcmBytes) {
        if (sourceId == -1) init();
        if (sourceId == -1) return;

        try {
            // Reclaim finished OpenAL buffers
            int processed = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_PROCESSED);
            while (processed-- > 0) {
                int oldBuf = AL10.alSourceUnqueueBuffers(sourceId);
                AL10.alDeleteBuffers(oldBuf);
            }

            // Drop excess if audio fell behind
            int queued = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED);
            if (queued >= MAX_QUEUED) return;

            ByteBuffer buf = BufferUtils.createByteBuffer(pcmBytes.length);
            buf.put(pcmBytes).flip();

            int alBuf = AL10.alGenBuffers();
            AL10.alBufferData(alBuf, AL10.AL_FORMAT_STEREO16, buf, 48000);
            AL10.alSourceQueueBuffers(sourceId, alBuf);

            int state = AL10.alGetSourcei(sourceId, AL10.AL_SOURCE_STATE);
            if (state != AL10.AL_PLAYING) {
                AL10.alSourcePlay(sourceId);
            }
        } catch (Exception ignored) {}
    }

    public static synchronized void shutdown() {
        if (sourceId == -1) return;
        try {
            AL10.alSourceStop(sourceId);
            int queued = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED);
            while (queued-- > 0) {
                int buf = AL10.alSourceUnqueueBuffers(sourceId);
                AL10.alDeleteBuffers(buf);
            }
            AL10.alDeleteSources(sourceId);
        } catch (Exception ignored) {
        } finally {
            sourceId = -1;
        }
    }
}
