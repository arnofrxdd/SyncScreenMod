package com.arnav.syncscreen;

import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avutil.AVChannelLayout;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.swresample.SwrContext;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.PointerPointer;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL10;

import java.nio.ByteBuffer;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avutil.*;
import static org.bytedeco.ffmpeg.global.swresample.*;

public class ClientAudioPlayer {
    private static int sourceId = -1;
    private static final int MAX_QUEUED = 40;

    private static AVCodecContext opusCtx;
    private static AVPacket opusPkt;
    private static AVFrame opusFrame;
    private static SwrContext swrCtx;
    private static BytePointer pcmOutPtr;
    private static PointerPointer<BytePointer> pcmOutPtrArr;
    private static boolean opusReady = false;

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

    private static synchronized void initOpus() {
        if (opusReady) return;
        try {
            AVCodec codec = avcodec_find_decoder(AV_CODEC_ID_OPUS);
            if (codec == null) return;
            opusCtx = avcodec_alloc_context3(codec);
            opusCtx.sample_rate(48000);
            AVChannelLayout chLayout = new AVChannelLayout();
            av_channel_layout_default(chLayout, 2);
            opusCtx.ch_layout(chLayout);
            if (avcodec_open2(opusCtx, codec, (AVDictionary) null) < 0) return;

            opusPkt = av_packet_alloc();
            opusFrame = av_frame_alloc();
            pcmOutPtr = new BytePointer(av_malloc(16384));
            pcmOutPtrArr = new PointerPointer<>(1);
            pcmOutPtrArr.put(0, pcmOutPtr);
            opusReady = true;
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    public static synchronized void enqueueOpus(byte[] opusBytes) {
        if (!opusReady) initOpus();
        if (!opusReady) return;
        try {
            BytePointer dataPtr = new BytePointer(opusBytes);
            opusPkt.data(dataPtr);
            opusPkt.size(opusBytes.length);
            int res = avcodec_send_packet(opusCtx, opusPkt);
            av_packet_unref(opusPkt);
            dataPtr.deallocate();
            if (res < 0) return;

            while (avcodec_receive_frame(opusCtx, opusFrame) >= 0) {
                if (swrCtx == null) {
                    swrCtx = new SwrContext();
                    AVChannelLayout outLayout = new AVChannelLayout();
                    av_channel_layout_default(outLayout, 2);
                    if (swr_alloc_set_opts2(
                        swrCtx,
                        outLayout, AV_SAMPLE_FMT_S16, 48000,
                        opusFrame.ch_layout(), opusFrame.format(), opusFrame.sample_rate(),
                        0, null
                    ) < 0 || swr_init(swrCtx) < 0) {
                        swrCtx = null;
                        continue;
                    }
                }
                int outSamples = swr_convert(swrCtx, pcmOutPtrArr, 4096, opusFrame.data(), opusFrame.nb_samples());
                if (outSamples > 0) {
                    int byteCount = outSamples * 2 * 2;
                    byte[] pcm = new byte[byteCount];
                    pcmOutPtr.get(pcm, 0, byteCount);
                    enqueuePcm(pcm);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized void enqueuePcm(byte[] pcmBytes) {
        if (sourceId == -1) init();
        if (sourceId == -1) return;

        try {
            int processed = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_PROCESSED);
            while (processed-- > 0) {
                int oldBuf = AL10.alSourceUnqueueBuffers(sourceId);
                AL10.alDeleteBuffers(oldBuf);
            }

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
