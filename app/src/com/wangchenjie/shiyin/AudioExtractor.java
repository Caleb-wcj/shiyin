package com.wangchenjie.shiyin;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;

import com.github.axet.lamejni.Lame;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

public final class AudioExtractor {
    public interface Progress {
        void onProgress(double value);
    }

    public static final class Result {
        public final int sampleRate;
        public final int channels;
        public final long durationUs;

        Result(int sampleRate, int channels, long durationUs) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.durationUs = durationUs;
        }

        public String durationLabel() {
            long seconds = durationUs / 1_000_000L;
            return String.format(java.util.Locale.CHINA, "%d:%02d", seconds / 60, seconds % 60);
        }
    }

    private AudioExtractor() {
    }

    public static Result extract(File input, File output, int bitrate, Progress progress)
            throws Exception {
        MediaExtractor extractor = openExtractor(input);

        MediaCodec codec = null;
        FileOutputStream out = null;
        Lame lame;
        try {
            lame = new Lame();
        } catch (Throwable t) {
            extractor.release();
            throw new IOException("MP3 编码组件加载失败：" + t.getMessage());
        }
        boolean lameOpen = false;

        try {
            int trackIndex = -1;
            MediaFormat format = null;
            Log.d("Shiyin", "media input " + input.length() + " bytes, tracks="
                    + extractor.getTrackCount());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                Log.d("Shiyin", "track " + i + " mime=" + mime);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    format = candidate;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) {
                throw new IOException("这个视频没有可提取的音轨");
            }
            extractor.selectTrack(trackIndex);

            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime == null) throw new IOException("无法识别音频格式");
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0L;
            int sampleRate = getInt(format, MediaFormat.KEY_SAMPLE_RATE, 44100);
            int channels = getInt(format, MediaFormat.KEY_CHANNEL_COUNT, 2);
            if (channels <= 0) channels = 2;
            ensureRate(sampleRate);

            try {
                codec = MediaCodec.createDecoderByType(mime);
            } catch (Exception e) {
                throw new IOException("手机不支持这个音频编码（" + mime + "）");
            }
            codec.configure(format, null, null, 0);
            codec.start();
            out = new FileOutputStream(output);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int pcmEncoding = AudioFormat.ENCODING_PCM_16BIT;
            long lastActivity = System.currentTimeMillis();
            int encodeChannels = channels > 2 ? 2 : channels;

            while (!outputDone) {
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        ByteBuffer inBuffer = codec.getInputBuffer(inIndex);
                        int sampleSize = inBuffer == null ? -1 : extractor.readSampleData(inBuffer, 0);
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long presentation = extractor.getSampleTime();
                            codec.queueInputBuffer(inIndex, 0, sampleSize,
                                    Math.max(0L, presentation), 0);
                            extractor.advance();
                            if (progress != null && durationUs > 0 && presentation > 0) {
                                progress.onProgress(Math.min(0.99,
                                        (double) presentation / (double) durationUs));
                            }
                        }
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    lastActivity = System.currentTimeMillis();
                    if (info.size > 0) {
                        if (!lameOpen) {
                            try {
                                lame.open(encodeChannels, sampleRate, bitrate, 2);
                            } catch (Throwable t) {
                                throw new IOException("MP3 编码器初始化失败：" + t.getMessage());
                            }
                            lameOpen = true;
                        }
                        ByteBuffer outBuffer = codec.getOutputBuffer(outIndex);
                        writePcm(lame, outBuffer, info, pcmEncoding, channels, out);
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outputFormat = codec.getOutputFormat();
                    sampleRate = getInt(outputFormat, MediaFormat.KEY_SAMPLE_RATE, sampleRate);
                    channels = getInt(outputFormat, MediaFormat.KEY_CHANNEL_COUNT, channels);
                    if (channels <= 0) channels = 2;
                    encodeChannels = channels > 2 ? 2 : channels;
                    if (outputFormat.containsKey("pcm-encoding")) {
                        pcmEncoding = outputFormat.getInteger("pcm-encoding");
                    }
                    ensureRate(sampleRate);
                } else if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (System.currentTimeMillis() - lastActivity > 120000) {
                        throw new IOException("音频转换超时，请重试");
                    }
                }
            }

            if (!lameOpen) {
                try {
                    lame.open(encodeChannels, sampleRate, bitrate, 2);
                } catch (Throwable t) {
                    throw new IOException("MP3 编码器初始化失败：" + t.getMessage());
                }
                lameOpen = true;
            }
            if (lameOpen) {
                byte[] tail = lame.close();
                lameOpen = false;
                if (tail != null && tail.length > 0) out.write(tail);
            }
            out.flush();
            if (output.length() < 1024) {
                throw new IOException("没有提取到音频");
            }
            return new Result(sampleRate, channels, durationUs);
        } finally {
            if (lameOpen) {
                try {
                    byte[] tail = lame.close();
                    if (tail != null && out != null) out.write(tail);
                } catch (Exception ignored) {
                }
            }
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Exception ignored) {
                }
                try {
                    codec.release();
                } catch (Exception ignored) {
                }
            }
            extractor.release();
        }
    }

    private static MediaExtractor openExtractor(File input) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(input.getAbsolutePath());
        } catch (IOException e) {
            extractor.release();
            Log.e("Shiyin", "setDataSource failed", e);
            throw new IOException("无法读取视频文件：" + e.getMessage(), e);
        }
        if (extractor.getTrackCount() > 0) return extractor;
        extractor.release();

        // Some Douyin files are QuickTime-branded ("qt  ") MP4s whose ftyp box
        // Android's extractor refuses. The box layout is otherwise ISO-BMFF,
        // so rewriting the brand to isom/mp42 makes it parseable.
        if (patchQuickTimeBrand(input)) {
            MediaExtractor patched = new MediaExtractor();
            try {
                patched.setDataSource(input.getAbsolutePath());
                Log.d("Shiyin", "patched ftyp brand, tracks=" + patched.getTrackCount());
                if (patched.getTrackCount() > 0) return patched;
                patched.release();
            } catch (IOException e) {
                patched.release();
            }
        }
        throw new IOException("这个视频的封装格式暂不支持");
    }

    private static boolean patchQuickTimeBrand(File file) {
        if (file.length() < 32) return false;
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            byte[] header = new byte[32];
            raf.readFully(header);
            if (header[4] != 'f' || header[5] != 't' || header[6] != 'y' || header[7] != 'p') {
                return false;
            }
            String major = new String(header, 8, 4, StandardCharsets.ISO_8859_1);
            int boxSize = ((header[0] & 0xFF) << 24) | ((header[1] & 0xFF) << 16)
                    | ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);
            if (!major.equals("qt  ") || boxSize < 20) return false;
            raf.seek(8);
            raf.write("isom".getBytes(StandardCharsets.ISO_8859_1));
            raf.seek(16);
            raf.write("mp42".getBytes(StandardCharsets.ISO_8859_1));
            Log.d("Shiyin", "rewrote QuickTime ftyp -> isom/mp42");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void writePcm(Lame lame, ByteBuffer buffer, MediaCodec.BufferInfo info,
                                 int pcmEncoding, int channels, FileOutputStream out)
            throws IOException {
        if (buffer == null || info.size <= 0) return;
        buffer.position(info.offset);
        buffer.limit(info.offset + info.size);

        short[] samples;
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            FloatBuffer floats = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer();
            int count = floats.remaining();
            samples = new short[count];
            for (int i = 0; i < count; i++) {
                float value = floats.get(i);
                if (value > 1f) value = 1f;
                if (value < -1f) value = -1f;
                samples[i] = (short) (value * 32767f);
            }
        } else if (pcmEncoding == 22) {
            IntBuffer ints = buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            int count = ints.remaining();
            samples = new short[count];
            for (int i = 0; i < count; i++) {
                samples[i] = (short) (ints.get(i) >> 16);
            }
        } else if (pcmEncoding == AudioFormat.ENCODING_PCM_8BIT) {
            int count = buffer.remaining();
            samples = new short[count];
            for (int i = 0; i < count; i++) {
                samples[i] = (short) (((buffer.get(i) & 0xFF) - 128) << 8);
            }
        } else if (pcmEncoding == 21) {
            throw new IOException("暂不支持 24 位音频");
        } else {
            ShortBuffer shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            int count = shorts.remaining();
            samples = new short[count];
            shorts.get(samples);
        }

        short[] interleaved = channels > 2 ? downmix(samples, channels) : samples;
        if (interleaved.length == 0) return;

        byte[] mp3;
        try {
            // The native wrapper divides "len" by the encoder's channel count,
            // so pass the total number of interleaved shorts.
            mp3 = lame.encode(interleaved, 0, interleaved.length);
        } catch (Throwable t) {
            throw new IOException("MP3 编码失败：" + t.getMessage());
        }
        if (mp3 != null && mp3.length > 0) {
            out.write(mp3);
        }
    }

    private static short[] downmix(short[] input, int channels) {
        int frames = input.length / channels;
        short[] output = new short[frames * 2];
        for (int frame = 0; frame < frames; frame++) {
            int left = 0;
            int right = 0;
            int leftCount = 0;
            int rightCount = 0;
            int base = frame * channels;
            for (int channel = 0; channel < channels; channel++) {
                int value = input[base + channel];
                if ((channel & 1) == 0) {
                    left += value;
                    leftCount++;
                } else {
                    right += value;
                    rightCount++;
                }
            }
            output[frame * 2] = (short) (left / Math.max(1, leftCount));
            output[frame * 2 + 1] = (short) (right / Math.max(1, rightCount));
        }
        return output;
    }

    private static void ensureRate(int sampleRate) throws IOException {
        switch (sampleRate) {
            case 8000:
            case 11025:
            case 12000:
            case 16000:
            case 22050:
            case 24000:
            case 32000:
            case 44100:
            case 48000:
                return;
            default:
                throw new IOException("音频采样率不支持（" + sampleRate + " Hz）");
        }
    }

    private static int getInt(MediaFormat format, String key, int fallback) {
        try {
            return format.containsKey(key) ? format.getInteger(key) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }
}
