package com.arnav.syncscreen;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avutil.AVBufferRef;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.swscale.SwsContext;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avutil.*;
import static org.bytedeco.ffmpeg.global.swscale.*;

public class ClientFrameStore {
    private static DynamicTexture texture;
    private static ResourceLocation textureId;
    private static int texWidth = 0;
    private static int texHeight = 0;

    private static final BlockingQueue<byte[]> frameQueue = new LinkedBlockingQueue<>(4);
    private static final AtomicBoolean uploadScheduled = new AtomicBoolean(false);
    private static volatile byte[] latestUploadBytes;
    private static volatile int latestW;
    private static volatile int latestH;
    private static volatile int latestStride;
    private static volatile boolean threadStarted = false;

    public static void updateH264Frame(byte[] annexBFrame) {
        if (!threadStarted) {
            threadStarted = true;
            Thread t = new Thread(ClientFrameStore::decodeLoop, "SyncScreen-FFmpeg-H264");
            t.setDaemon(true);
            t.start();
        }
        if (frameQueue.remainingCapacity() == 0) {
            frameQueue.poll();
        }
        frameQueue.offer(annexBFrame);
    }

    private static void decodeLoop() {
        av_log_set_level(AV_LOG_ERROR);

        AVCodec codec = avcodec_find_decoder(AV_CODEC_ID_H264);
        if (codec == null) {
            System.err.println("[SyncScreen] FFmpeg H.264 decoder not found!");
            return;
        }

        AVCodecContext ctx = avcodec_alloc_context3(codec);
        ctx.thread_count(4);
        ctx.flags(ctx.flags() | AV_CODEC_FLAG_LOW_DELAY);

        // Try hardware acceleration (VideoToolbox on macOS Apple Silicon, D3D11VA on Windows)
        AVBufferRef hwDeviceCtx = new AVBufferRef();
        int hwType = detectHwDeviceType();
        boolean hwEnabled = false;
        if (hwType != AV_HWDEVICE_TYPE_NONE) {
            if (av_hwdevice_ctx_create(hwDeviceCtx, hwType, (String) null, null, 0) >= 0) {
                ctx.hw_device_ctx(av_buffer_ref(hwDeviceCtx));
                hwEnabled = true;
                System.out.println("[SyncScreen] Hardware H.264 decode enabled (type=" + hwType + ")");
            }
        }

        if (avcodec_open2(ctx, codec, (AVDictionary) null) < 0) {
            System.err.println("[SyncScreen] Failed to open FFmpeg H.264 codec");
            return;
        }

        AVPacket pkt = av_packet_alloc();
        AVFrame frame = av_frame_alloc();
        AVFrame swFrame = av_frame_alloc();
        AVFrame rgbaFrame = av_frame_alloc();
        SwsContext swsCtx = null;
        int rgbaW = 0;
        int rgbaH = 0;
        BytePointer rgbaBuffer = null;
        byte[][] uploadBuffers = new byte[2][];
        int bufIdx = 0;

        while (true) {
            try {
                byte[] au = frameQueue.take();
                BytePointer dataPtr = new BytePointer(au);
                pkt.data(dataPtr);
                pkt.size(au.length);

                int sendRes = avcodec_send_packet(ctx, pkt);
                av_packet_unref(pkt);
                dataPtr.deallocate();
                if (sendRes < 0) continue;

                while (avcodec_receive_frame(ctx, frame) >= 0) {
                    AVFrame srcFrame = frame;
                    if (hwEnabled && frame.format() == AV_PIX_FMT_VIDEOTOOLBOX) {
                        if (av_hwframe_transfer_data(swFrame, frame, 0) >= 0) {
                            srcFrame = swFrame;
                        } else {
                            continue;
                        }
                    } else if (hwEnabled && isHwFormat(frame.format())) {
                        if (av_hwframe_transfer_data(swFrame, frame, 0) >= 0) {
                            srcFrame = swFrame;
                        } else {
                            continue;
                        }
                    }

                    int w = srcFrame.width();
                    int h = srcFrame.height();
                    if (w <= 0 || h <= 0) continue;

                    if (rgbaW != w || rgbaH != h || rgbaBuffer == null) {
                        if (rgbaBuffer != null) av_free(rgbaBuffer);
                        int numBytes = av_image_get_buffer_size(AV_PIX_FMT_RGBA, w, h, 1);
                        rgbaBuffer = new BytePointer(av_malloc(numBytes));
                        av_image_fill_arrays(rgbaFrame.data(), rgbaFrame.linesize(), rgbaBuffer, AV_PIX_FMT_RGBA, w, h, 1);
                        rgbaW = w;
                        rgbaH = h;
                    }

                    swsCtx = sws_getCachedContext(
                        swsCtx,
                        w, h, srcFrame.format(),
                        w, h, AV_PIX_FMT_RGBA,
                        SWS_BILINEAR, null, null, (double[]) null
                    );
                    if (swsCtx == null) continue;

                    sws_scale(swsCtx, srcFrame.data(), srcFrame.linesize(), 0, h, rgbaFrame.data(), rgbaFrame.linesize());

                    int stride = rgbaFrame.linesize(0);
                    int byteCount = stride * h;
                    if (uploadBuffers[bufIdx] == null || uploadBuffers[bufIdx].length != byteCount) {
                        uploadBuffers[bufIdx] = new byte[byteCount];
                    }
                    final byte[] copy = uploadBuffers[bufIdx];
                    bufIdx ^= 1;
                    rgbaFrame.data(0).get(copy, 0, byteCount);

                    latestUploadBytes = copy;
                    latestW = w;
                    latestH = h;
                    latestStride = stride;

                    if (uploadScheduled.compareAndSet(false, true)) {
                        Minecraft.getInstance().execute(() -> {
                            uploadScheduled.set(false);
                            byte[] pixels = latestUploadBytes;
                            int uw = latestW;
                            int uh = latestH;
                            int uStride = latestStride;
                            if (pixels == null || uw <= 0 || uh <= 0) return;

                            if (texture == null || texWidth != uw || texHeight != uh) {
                                if (texture != null) texture.close();
                                texture = new DynamicTexture(new NativeImage(uw, uh, false));
                                texWidth = uw;
                                texHeight = uh;
                                textureId = Minecraft.getInstance().getTextureManager().register("syncscreen_live", texture);
                            }
                            NativeImage nativeImg = texture.getPixels();
                            if (nativeImg != null) {
                                IntBuffer intBuf = ByteBuffer.wrap(pixels).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
                                int rowInts = uStride / 4;
                                for (int y = 0; y < uh; y++) {
                                    int rowOffset = y * rowInts;
                                    for (int x = 0; x < uw; x++) {
                                        nativeImg.setPixelRGBA(x, y, intBuf.get(rowOffset + x));
                                    }
                                }
                                texture.upload();
                            }
                        });
                    }
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }
    }

    private static int detectHwDeviceType() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("mac")) return AV_HWDEVICE_TYPE_VIDEOTOOLBOX;
        if (os.contains("win")) return AV_HWDEVICE_TYPE_D3D11VA;
        return AV_HWDEVICE_TYPE_NONE;
    }

    private static boolean isHwFormat(int fmt) {
        return fmt == AV_PIX_FMT_VIDEOTOOLBOX || fmt == AV_PIX_FMT_D3D11 || fmt == AV_PIX_FMT_DXVA2_VLD;
    }

    public static ResourceLocation getTextureId() {
        return textureId;
    }
}
