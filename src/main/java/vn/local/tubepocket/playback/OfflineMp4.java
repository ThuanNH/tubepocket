package vn.local.tubepocket.playback;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Joins clear H.264 and AAC tracks without decoding or transcoding. */
final class OfflineMp4 {
    static final String INCOMPATIBLE = "Compatible video and audio could not be combined.";
    static final String PROTECTED = "Protected tracks cannot be downloaded.";
    private static final int MAX_SAMPLE_BYTES = 16 * 1024 * 1024;

    interface Checkpoint {
        void check(long writtenBytes) throws IOException;
    }

    static void mux(File picture, File sound, File output, Checkpoint checkpoint) throws IOException {
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            checkpoint.check(0);
            video.setDataSource(picture.getAbsolutePath());
            audio.setDataSource(sound.getAbsolutePath());
            MediaFormat vf = selectClearTrack(video, MediaFormat.MIMETYPE_VIDEO_AVC);
            MediaFormat af = selectClearTrack(audio, MediaFormat.MIMETYPE_AUDIO_AAC);
            long vt = video.getSampleTime();
            long at = audio.getSampleTime();
            if (vt < 0 || at < 0) throw new IOException(INCOMPATIBLE);
            long origin = Math.min(vt, at);

            muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (vf.containsKey(MediaFormat.KEY_ROTATION)) {
                int rotation = vf.getInteger(MediaFormat.KEY_ROTATION);
                if (rotation == 90 || rotation == 180 || rotation == 270) muxer.setOrientationHint(rotation);
            }
            int videoTrack = muxer.addTrack(vf);
            int audioTrack = muxer.addTrack(af);
            muxer.start();

            // API 26–27 does not expose getSampleSize; keep a bounded fallback input buffer.
            ByteBuffer buffer = ByteBuffer.allocateDirect(Build.VERSION.SDK_INT >= 28 ? 64 * 1024 : MAX_SAMPLE_BYTES);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long written = 0;
            while (vt >= 0 || at >= 0) {
                checkpoint.check(written);
                boolean pictureNext = vt >= 0 && (at < 0 || vt <= at);
                MediaExtractor input = pictureNext ? video : audio;
                long timeUs = (pictureNext ? vt : at) - origin;
                int flags = input.getSampleFlags();
                if ((flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) throw new IOException(PROTECTED);
                if ((flags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0 || timeUs < 0)
                    throw new IOException(INCOMPATIBLE);
                if (Build.VERSION.SDK_INT >= 28) {
                    long size = input.getSampleSize();
                    if (size <= 0 || size > MAX_SAMPLE_BYTES) throw new IOException(INCOMPATIBLE);
                    if (size > buffer.capacity()) {
                        int capacity = Math.min(MAX_SAMPLE_BYTES,
                                Math.max((int) size, buffer.capacity() * 2));
                        buffer = ByteBuffer.allocateDirect(capacity);
                    }
                }
                buffer.clear();
                int size = input.readSampleData(buffer, 0);
                if (size <= 0 || size > buffer.capacity()) throw new IOException(INCOMPATIBLE);
                buffer.position(0);
                buffer.limit(size);
                int keyFrame = (flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, timeUs, keyFrame);
                muxer.writeSampleData(pictureNext ? videoTrack : audioTrack, buffer, info);
                written += size;
                input.advance();
                if (pictureNext) vt = input.getSampleTime();
                else at = input.getSampleTime();
            }
            checkpoint.check(written);
            muxer.stop();
        } catch (RuntimeException error) {
            // Native/parser error messages are not useful to the user and may reference a path.
            throw new IOException(INCOMPATIBLE, error);
        } finally {
            video.release();
            audio.release();
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (RuntimeException ignored) {
                    // The store checks and commits the output only if mux above finished successfully.
                }
            }
        }
    }

    private static MediaFormat selectClearTrack(MediaExtractor source, String mime) throws IOException {
        if (source.getDrmInitData() != null || source.getPsshInfo() != null)
            throw new IOException(PROTECTED);
        if (source.getTrackCount() != 1) throw new IOException(INCOMPATIBLE);
        MediaFormat format = source.getTrackFormat(0);
        if (!mime.equals(format.getString(MediaFormat.KEY_MIME))) throw new IOException(INCOMPATIBLE);
        source.selectTrack(0);
        return format;
    }

    private OfflineMp4() {}
}
