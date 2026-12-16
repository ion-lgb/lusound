#define _FILE_OFFSET_BITS 64

#include "sonora_ffmpeg.h"

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavformat/avio.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>

#include <ctype.h>
#include <errno.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/stat.h>
#include <unistd.h>

#define SONORA_AVIO_BUFFER_SIZE 65536

const char *sonora_ffmpeg_version_string(void) {
    return av_version_info();
}

static void write_err(char *buf, size_t buf_len, const char *msg) {
    if (buf && buf_len > 0) {
        snprintf(buf, buf_len, "%s", msg ? msg : "Unknown error");
    }
}

static void write_av_err(char *buf, size_t buf_len, const char *prefix, int errnum) {
    if (buf && buf_len > 0) {
        char av_err[AV_ERROR_MAX_STRING_SIZE] = {0};
        av_strerror(errnum, av_err, sizeof(av_err));
        snprintf(buf, buf_len, "%s: %s", prefix, av_err);
    }
}

static char *dup_cstr(const char *s) {
    if (!s) return NULL;
    size_t len = strlen(s);
    char *copy = (char *)malloc(len + 1);
    if (copy) {
        memcpy(copy, s, len + 1);
    }
    return copy;
}

static bool is_http_url(const char *url) {
    if (!url) return false;
    return strncasecmp(url, "http://", 7) == 0 || strncasecmp(url, "https://", 8) == 0;
}

static bool is_dsd_codec(enum AVCodecID id) {
    switch (id) {
    case AV_CODEC_ID_DSD_LSBF:
    case AV_CODEC_ID_DSD_MSBF:
    case AV_CODEC_ID_DSD_LSBF_PLANAR:
    case AV_CODEC_ID_DSD_MSBF_PLANAR:
        return true;
    default:
        return false;
    }
}

static bool is_lossless_codec(enum AVCodecID id) {
    if (is_dsd_codec(id)) return true;
    switch (id) {
    case AV_CODEC_ID_FLAC:
    case AV_CODEC_ID_ALAC:
    case AV_CODEC_ID_APE:
    case AV_CODEC_ID_WAVPACK:
    case AV_CODEC_ID_TAK:
    case AV_CODEC_ID_TTA:
    case AV_CODEC_ID_SHORTEN:
    case AV_CODEC_ID_MLP:
    case AV_CODEC_ID_TRUEHD:
    case AV_CODEC_ID_PCM_S16LE:
    case AV_CODEC_ID_PCM_S16BE:
    case AV_CODEC_ID_PCM_S24LE:
    case AV_CODEC_ID_PCM_S24BE:
    case AV_CODEC_ID_PCM_S32LE:
    case AV_CODEC_ID_PCM_S32BE:
    case AV_CODEC_ID_PCM_F32LE:
    case AV_CODEC_ID_PCM_F32BE:
    case AV_CODEC_ID_PCM_F64LE:
    case AV_CODEC_ID_PCM_F64BE:
    case AV_CODEC_ID_PCM_U8:
        return true;
    default:
        return false;
    }
}

static int32_t detect_bit_depth(const AVCodecParameters *par, const AVCodecContext *ctx) {
    if (par && par->bits_per_raw_sample > 0) {
        return par->bits_per_raw_sample;
    }
    if (par && par->bits_per_coded_sample > 0) {
        return par->bits_per_coded_sample;
    }
    if (ctx && ctx->bits_per_raw_sample > 0) {
        return ctx->bits_per_raw_sample;
    }
    if (ctx) {
        int bytes = av_get_bytes_per_sample(ctx->sample_fmt);
        if (bytes > 0) {
            return bytes * 8;
        }
    }
    return 0;
}

// MARK: - Zero-Copy Android SAF File Descriptor AVIOContext

typedef struct sonora_fd_io {
    int fd;
    int64_t size;
} sonora_fd_io_t;

static int fd_read_packet(void *opaque, uint8_t *buf, int buf_size) {
    sonora_fd_io_t *io = (sonora_fd_io_t *)opaque;
    if (!io || io->fd < 0 || !buf || buf_size <= 0) {
        return AVERROR(EINVAL);
    }
    ssize_t n;
    do {
        n = read(io->fd, buf, (size_t)buf_size);
    } while (n < 0 && errno == EINTR);
    if (n == 0) {
        return AVERROR_EOF;
    }
    if (n < 0) {
        return AVERROR(errno);
    }
    return (int)n;
}

static int64_t fd_seek(void *opaque, int64_t offset, int whence) {
    sonora_fd_io_t *io = (sonora_fd_io_t *)opaque;
    if (!io || io->fd < 0) {
        return AVERROR(EINVAL);
    }
    if (whence == AVSEEK_SIZE) {
        struct stat st;
        if (fstat(io->fd, &st) == 0 && st.st_size > 0) {
            return (int64_t)st.st_size;
        }
        return io->size > 0 ? io->size : AVERROR(ENOSYS);
    }
    int clean_whence = whence & ~AVSEEK_FORCE;
    off_t res = lseek(io->fd, (off_t)offset, clean_whence);
    if (res < 0) {
        return AVERROR(errno);
    }
    return (int64_t)res;
}

static int open_fd_avio(
    int raw_fd,
    AVFormatContext *fmt,
    sonora_fd_io_t **out_io,
    AVIOContext **out_avio,
    char *err_buf,
    size_t err_buf_len
) {
    if (raw_fd < 0 || !fmt || !out_io || !out_avio) {
        write_err(err_buf, err_buf_len, "Invalid fd arguments");
        return AVERROR(EINVAL);
    }
    int dup_fd = dup(raw_fd);
    if (dup_fd < 0) {
        write_err(err_buf, err_buf_len, strerror(errno));
        return AVERROR(errno);
    }
    lseek(dup_fd, 0, SEEK_SET);

    sonora_fd_io_t *io = (sonora_fd_io_t *)calloc(1, sizeof(sonora_fd_io_t));
    if (!io) {
        close(dup_fd);
        write_err(err_buf, err_buf_len, "Out of memory");
        return AVERROR(ENOMEM);
    }
    io->fd = dup_fd;
    struct stat st;
    io->size = (fstat(dup_fd, &st) == 0 && st.st_size > 0) ? (int64_t)st.st_size : -1;

    unsigned char *avio_buf = (unsigned char *)av_malloc(SONORA_AVIO_BUFFER_SIZE);
    if (!avio_buf) {
        close(dup_fd);
        free(io);
        write_err(err_buf, err_buf_len, "av_malloc AVIO buffer failed");
        return AVERROR(ENOMEM);
    }

    AVIOContext *avio = avio_alloc_context(
        avio_buf,
        SONORA_AVIO_BUFFER_SIZE,
        0,
        io,
        fd_read_packet,
        NULL,
        fd_seek
    );
    if (!avio) {
        av_free(avio_buf);
        close(dup_fd);
        free(io);
        write_err(err_buf, err_buf_len, "avio_alloc_context failed");
        return AVERROR(ENOMEM);
    }

    fmt->pb = avio;
    fmt->flags |= AVFMT_FLAG_CUSTOM_IO;
    *out_io = io;
    *out_avio = avio;
    return 0;
}

static void close_fd_avio(AVIOContext **avio_ptr, sonora_fd_io_t **io_ptr) {
    if (avio_ptr && *avio_ptr) {
        av_freep(&(*avio_ptr)->buffer);
        avio_context_free(avio_ptr);
    }
    if (io_ptr && *io_ptr) {
        if ((*io_ptr)->fd >= 0) {
            close((*io_ptr)->fd);
            (*io_ptr)->fd = -1;
        }
        free(*io_ptr);
        *io_ptr = NULL;
    }
}

// MARK: - Decoder

struct sonora_decoder {
    AVFormatContext *fmt_ctx;
    AVIOContext *custom_avio;
    sonora_fd_io_t *fd_io;
    AVCodecContext *codec_ctx;
    SwrContext *swr_ctx;
    AVPacket *pkt;
    AVFrame *frame;
    int stream_idx;

    int32_t out_sample_rate;
    int32_t out_channels;

    double range_start;
    double range_end; // <= 0 means until EOF
    double skip_until_sec;
    double cursor_sec;
    bool packet_eof;
    bool codec_flushed;
    bool swr_flushed;

    float *staging;
    int32_t staging_cap_frames;
    int32_t staging_read_frame;
    int32_t staging_write_frame;

    _Atomic bool aborted;
};

static int decoder_interrupt_cb(void *opaque) {
    sonora_decoder_t *dec = (sonora_decoder_t *)opaque;
    if (!dec) return 0;
    return atomic_load_explicit(&dec->aborted, memory_order_acquire) ? 1 : 0;
}

static int ensure_staging_capacity(sonora_decoder_t *dec, int32_t needed_frames) {
    int32_t unread = dec->staging_write_frame - dec->staging_read_frame;
    if (dec->staging_read_frame > 0 && unread > 0) {
        memmove(
            dec->staging,
            dec->staging + (size_t)dec->staging_read_frame * (size_t)dec->out_channels,
            (size_t)unread * (size_t)dec->out_channels * sizeof(float)
        );
    }
    dec->staging_read_frame = 0;
    dec->staging_write_frame = unread;

    if (needed_frames > INT32_MAX - unread) {
        return AVERROR(ENOMEM);
    }
    int32_t required = unread + needed_frames;
    if (required <= dec->staging_cap_frames) {
        return 0;
    }

    int32_t new_cap = dec->staging_cap_frames > 0 ? dec->staging_cap_frames : 8192;
    while (new_cap < required) {
        if (new_cap > INT32_MAX / 2) {
            new_cap = required;
            break;
        }
        new_cap *= 2;
    }
    float *resized = (float *)realloc(dec->staging, (size_t)new_cap * (size_t)dec->out_channels * sizeof(float));
    if (!resized) {
        return AVERROR(ENOMEM);
    }
    dec->staging = resized;
    dec->staging_cap_frames = new_cap;
    return 0;
}

static void reset_staging(sonora_decoder_t *dec) {
    dec->staging_read_frame = 0;
    dec->staging_write_frame = 0;
}

static int perform_seek_internal(sonora_decoder_t *dec, double abs_seconds) {
    if (abs_seconds < 0.0) abs_seconds = 0.0;

    AVStream *st = dec->fmt_ctx->streams[dec->stream_idx];
    double tb = av_q2d(st->time_base);
    int64_t ts = tb > 0.0 ? (int64_t)(abs_seconds / tb) : 0;
    if (st->start_time != AV_NOPTS_VALUE) {
        ts += st->start_time;
    }

    bool fell_back_to_start = false;
    int ret = av_seek_frame(dec->fmt_ctx, dec->stream_idx, ts, AVSEEK_FLAG_BACKWARD);
    if (ret < 0 && abs_seconds > 0.0) {
        ret = av_seek_frame(dec->fmt_ctx, dec->stream_idx, 0, AVSEEK_FLAG_BACKWARD);
        if (ret >= 0) {
            fell_back_to_start = true;
        }
    }
    avcodec_flush_buffers(dec->codec_ctx);
    swr_init(dec->swr_ctx);
    reset_staging(dec);
    dec->skip_until_sec = abs_seconds;
    dec->cursor_sec = (ret < 0 || fell_back_to_start) ? 0.0 : abs_seconds;
    dec->packet_eof = false;
    dec->codec_flushed = false;
    dec->swr_flushed = false;
    return ret;
}

static sonora_decoder_t *alloc_decoder_base(double range_start, double range_end, char *err_buf, size_t err_buf_len) {
    sonora_decoder_t *dec = (sonora_decoder_t *)calloc(1, sizeof(sonora_decoder_t));
    if (!dec) {
        write_err(err_buf, err_buf_len, "Out of memory");
        return NULL;
    }
    dec->stream_idx = -1;
    dec->out_channels = 2;
    dec->range_start = range_start > 0.0 ? range_start : 0.0;
    dec->range_end = range_end > 0.0 ? range_end : 0.0;
    dec->cursor_sec = dec->range_start;
    atomic_init(&dec->aborted, false);

    dec->fmt_ctx = avformat_alloc_context();
    if (!dec->fmt_ctx) {
        write_err(err_buf, err_buf_len, "avformat_alloc_context failed");
        sonora_decoder_close(dec);
        return NULL;
    }
    dec->fmt_ctx->interrupt_callback.callback = decoder_interrupt_cb;
    dec->fmt_ctx->interrupt_callback.opaque = dec;
    return dec;
}

static sonora_decoder_t *finish_decoder_init(
    sonora_decoder_t *dec,
    int32_t target_sample_rate,
    sonora_stream_info_t *out_info,
    char *err_buf,
    size_t err_buf_len
) {
    int ret = avformat_find_stream_info(dec->fmt_ctx, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_find_stream_info failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    const AVCodec *codec = NULL;
    int stream_idx = av_find_best_stream(dec->fmt_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
    if (stream_idx < 0 || !codec) {
        write_err(err_buf, err_buf_len, "No audio stream found");
        sonora_decoder_close(dec);
        return NULL;
    }
    dec->stream_idx = stream_idx;
    AVStream *st = dec->fmt_ctx->streams[stream_idx];

    dec->codec_ctx = avcodec_alloc_context3(codec);
    if (!dec->codec_ctx) {
        write_err(err_buf, err_buf_len, "avcodec_alloc_context3 failed");
        sonora_decoder_close(dec);
        return NULL;
    }

    ret = avcodec_parameters_to_context(dec->codec_ctx, st->codecpar);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avcodec_parameters_to_context failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }
    dec->codec_ctx->pkt_timebase = st->time_base;

    ret = avcodec_open2(dec->codec_ctx, codec, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avcodec_open2 failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    int32_t src_sr = dec->codec_ctx->sample_rate > 0 ? dec->codec_ctx->sample_rate : 44100;
    bool dsd = is_dsd_codec(codec->id);
    int32_t out_sr = target_sample_rate > 0 ? target_sample_rate : src_sr;
    if (target_sample_rate <= 0 && dsd && out_sr > 176400) {
        out_sr = 176400;
    }
    dec->out_sample_rate = out_sr;

    AVChannelLayout out_ch_layout = {0};
    av_channel_layout_default(&out_ch_layout, dec->out_channels);

    AVChannelLayout in_ch_layout = {0};
    if (dec->codec_ctx->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&in_ch_layout, &dec->codec_ctx->ch_layout);
    } else {
        av_channel_layout_default(&in_ch_layout, 2);
    }

    ret = swr_alloc_set_opts2(
        &dec->swr_ctx,
        &out_ch_layout,
        AV_SAMPLE_FMT_FLT,
        out_sr,
        &in_ch_layout,
        dec->codec_ctx->sample_fmt,
        src_sr,
        0,
        NULL
    );
    av_channel_layout_uninit(&out_ch_layout);
    av_channel_layout_uninit(&in_ch_layout);

    if (ret < 0 || !dec->swr_ctx) {
        write_av_err(err_buf, err_buf_len, "swr_alloc_set_opts2 failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    ret = swr_init(dec->swr_ctx);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "swr_init failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    dec->pkt = av_packet_alloc();
    dec->frame = av_frame_alloc();
    if (!dec->pkt || !dec->frame) {
        write_err(err_buf, err_buf_len, "Failed to allocate AVPacket/AVFrame");
        sonora_decoder_close(dec);
        return NULL;
    }

    if (dec->range_start > 0.0) {
        ret = perform_seek_internal(dec, dec->range_start);
        if (ret < 0) {
            write_av_err(err_buf, err_buf_len, "Initial seek to range_start failed", ret);
            sonora_decoder_close(dec);
            return NULL;
        }
    }

    if (out_info) {
        memset(out_info, 0, sizeof(*out_info));
        double total_dur = 0.0;
        if (st->duration != AV_NOPTS_VALUE && st->duration > 0) {
            total_dur = (double)st->duration * av_q2d(st->time_base);
        } else if (dec->fmt_ctx->duration != AV_NOPTS_VALUE && dec->fmt_ctx->duration > 0) {
            total_dur = (double)dec->fmt_ctx->duration / (double)AV_TIME_BASE;
        }
        if (dec->range_end > dec->range_start) {
            out_info->duration_seconds = dec->range_end - dec->range_start;
        } else if (total_dur > dec->range_start) {
            out_info->duration_seconds = total_dur - dec->range_start;
        } else {
            out_info->duration_seconds = total_dur;
        }

        out_info->source_sample_rate = dsd ? (src_sr * 8) : src_sr;
        out_info->output_sample_rate = out_sr;
        out_info->source_channels = dec->codec_ctx->ch_layout.nb_channels;
        out_info->output_channels = dec->out_channels;
        out_info->bit_depth = dsd ? 1 : detect_bit_depth(st->codecpar, dec->codec_ctx);
        int64_t br = st->codecpar->bit_rate > 0 ? st->codecpar->bit_rate : dec->fmt_ctx->bit_rate;
        out_info->bitrate_kbps = br > 0 ? (int32_t)(br / 1000) : 0;
        snprintf(out_info->codec_name, sizeof(out_info->codec_name), "%s", codec->name ? codec->name : "");
        out_info->is_dsd = dsd;
        out_info->is_lossless = is_lossless_codec(codec->id);
    }

    return dec;
}

sonora_decoder_t *sonora_decoder_open(
    const char *url,
    const char *headers_crlf,
    double range_start,
    double range_end,
    int32_t target_sample_rate,
    sonora_stream_info_t *out_info,
    char *err_buf,
    size_t err_buf_len
) {
    if (!url || url[0] == '\0') {
        write_err(err_buf, err_buf_len, "Empty audio URL");
        return NULL;
    }

    sonora_decoder_t *dec = alloc_decoder_base(range_start, range_end, err_buf, err_buf_len);
    if (!dec) return NULL;

    AVDictionary *opts = NULL;
    if (is_http_url(url)) {
        av_dict_set(&opts, "reconnect", "1", 0);
        av_dict_set(&opts, "reconnect_streamed", "1", 0);
        av_dict_set(&opts, "reconnect_delay_max", "5", 0);
        av_dict_set(&opts, "timeout", "15000000", 0);
        av_dict_set(&opts, "user_agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36", 0);
        if (headers_crlf && headers_crlf[0] != '\0') {
            av_dict_set(&opts, "headers", headers_crlf, 0);
        }
    }

    int ret = avformat_open_input(&dec->fmt_ctx, url, NULL, &opts);
    av_dict_free(&opts);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_open_input failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    return finish_decoder_init(dec, target_sample_rate, out_info, err_buf, err_buf_len);
}

sonora_decoder_t *sonora_decoder_open_fd(
    int fd,
    const char *filename_hint,
    double range_start,
    double range_end,
    int32_t target_sample_rate,
    sonora_stream_info_t *out_info,
    char *err_buf,
    size_t err_buf_len
) {
    if (fd < 0) {
        write_err(err_buf, err_buf_len, "Invalid file descriptor");
        return NULL;
    }

    sonora_decoder_t *dec = alloc_decoder_base(range_start, range_end, err_buf, err_buf_len);
    if (!dec) return NULL;

    int io_ret = open_fd_avio(fd, dec->fmt_ctx, &dec->fd_io, &dec->custom_avio, err_buf, err_buf_len);
    if (io_ret < 0) {
        sonora_decoder_close(dec);
        return NULL;
    }

    int ret = avformat_open_input(&dec->fmt_ctx, filename_hint ? filename_hint : "", NULL, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_open_input failed", ret);
        sonora_decoder_close(dec);
        return NULL;
    }

    return finish_decoder_init(dec, target_sample_rate, out_info, err_buf, err_buf_len);
}

static int decode_and_stage_frame(sonora_decoder_t *dec, AVFrame *frame, bool *hit_range_end) {
    if (!frame || frame->nb_samples <= 0 || !frame->extended_data) {
        return 0;
    }
    AVStream *st = dec->fmt_ctx->streams[dec->stream_idx];
    double in_sr = (double)(dec->codec_ctx->sample_rate > 0 ? dec->codec_ctx->sample_rate : 44100);
    double frame_dur = (double)frame->nb_samples / in_sr;

    double frame_pts = dec->cursor_sec;
    if (frame->best_effort_timestamp != AV_NOPTS_VALUE) {
        int64_t raw_pts = frame->best_effort_timestamp;
        if (st->start_time != AV_NOPTS_VALUE) {
            raw_pts -= st->start_time;
        }
        frame_pts = (double)raw_pts * av_q2d(st->time_base);
        if (frame_pts < 0.0) frame_pts = 0.0;
    }
    dec->cursor_sec = frame_pts + frame_dur;

    double lower_bound = dec->skip_until_sec > dec->range_start ? dec->skip_until_sec : dec->range_start;

    if (lower_bound > 0.0 && frame_pts + frame_dur <= lower_bound) {
        return 0;
    }

    if (dec->range_end > 0.0 && frame_pts >= dec->range_end) {
        *hit_range_end = true;
        return 0;
    }

    int64_t max_out_samples = swr_get_out_samples(dec->swr_ctx, frame->nb_samples);
    if (max_out_samples <= 0) {
        max_out_samples = (int64_t)av_rescale_rnd(frame->nb_samples, dec->out_sample_rate, (int64_t)in_sr, AV_ROUND_UP) + 64;
    }

    int err = ensure_staging_capacity(dec, (int32_t)max_out_samples);
    if (err < 0) return err;

    uint8_t *out_planes[1] = {
        (uint8_t *)(dec->staging + (size_t)dec->staging_write_frame * (size_t)dec->out_channels)
    };
    int converted = swr_convert(
        dec->swr_ctx,
        out_planes,
        (int)max_out_samples,
        (const uint8_t *const *)frame->extended_data,
        frame->nb_samples
    );
    if (converted < 0) {
        return converted;
    }

    int32_t trim_head = 0;
    if (lower_bound > 0.0 && frame_pts < lower_bound) {
        double skip_sec = lower_bound - frame_pts;
        double trim_d = skip_sec * (double)dec->out_sample_rate;
        if (trim_d >= (double)converted) {
            return 0;
        }
        trim_head = trim_d > 0.0 ? (int32_t)trim_d : 0;
    }
    if (dec->skip_until_sec > 0.0 && frame_pts + frame_dur >= dec->skip_until_sec) {
        dec->skip_until_sec = 0.0;
    }

    int32_t usable = converted - trim_head;
    if (dec->range_end > 0.0 && frame_pts + frame_dur > dec->range_end) {
        double keep_sec = dec->range_end - (frame_pts > lower_bound ? frame_pts : lower_bound);
        double keep_d = keep_sec > 0.0 ? keep_sec * (double)dec->out_sample_rate : 0.0;
        if (keep_d <= 0.0) {
            usable = 0;
        } else if (keep_d < (double)usable) {
            usable = (int32_t)keep_d;
        }
        *hit_range_end = true;
    }

    if (trim_head > 0 && usable > 0) {
        float *base = dec->staging + (size_t)dec->staging_write_frame * (size_t)dec->out_channels;
        memmove(
            base,
            base + (size_t)trim_head * (size_t)dec->out_channels,
            (size_t)usable * (size_t)dec->out_channels * sizeof(float)
        );
    }

    dec->staging_write_frame += usable;
    return 0;
}

int sonora_decoder_read_pcm(
    sonora_decoder_t *dec,
    float *out_interleaved,
    int32_t max_frames,
    int32_t *out_frames_read,
    bool *out_eof
) {
    if (!dec || !out_interleaved || max_frames <= 0) {
        return AVERROR(EINVAL);
    }
    if (out_frames_read) *out_frames_read = 0;
    if (out_eof) *out_eof = false;

    if (atomic_load_explicit(&dec->aborted, memory_order_acquire)) {
        if (out_eof) *out_eof = true;
        return 0;
    }

    bool hit_range_end = false;

    while ((dec->staging_write_frame - dec->staging_read_frame) < max_frames &&
           !dec->swr_flushed &&
           !hit_range_end &&
           !atomic_load_explicit(&dec->aborted, memory_order_acquire)) {
        int ret = avcodec_receive_frame(dec->codec_ctx, dec->frame);
        if (ret == 0) {
            int stage_err = decode_and_stage_frame(dec, dec->frame, &hit_range_end);
            av_frame_unref(dec->frame);
            if (stage_err < 0) return stage_err;
            continue;
        }

        if (ret == AVERROR_EOF) {
            int delayed = swr_get_out_samples(dec->swr_ctx, 0);
            if (delayed > 0) {
                int cap_err = ensure_staging_capacity(dec, delayed);
                if (cap_err < 0) return cap_err;
                uint8_t *out_planes[1] = {
                    (uint8_t *)(dec->staging + (size_t)dec->staging_write_frame * (size_t)dec->out_channels)
                };
                int flushed = swr_convert(dec->swr_ctx, out_planes, delayed, NULL, 0);
                if (flushed > 0) {
                    dec->staging_write_frame += flushed;
                }
            }
            dec->swr_flushed = true;
            break;
        }

        if (ret != AVERROR(EAGAIN)) {
            return ret;
        }

        if (dec->packet_eof) {
            if (!dec->codec_flushed) {
                avcodec_send_packet(dec->codec_ctx, NULL);
                dec->codec_flushed = true;
            }
            continue;
        }

        int read_ret = av_read_frame(dec->fmt_ctx, dec->pkt);
        if (read_ret < 0) {
            if (read_ret == AVERROR_EXIT || atomic_load_explicit(&dec->aborted, memory_order_acquire)) {
                if (out_eof) *out_eof = true;
                return 0;
            }
            dec->packet_eof = true;
            avcodec_send_packet(dec->codec_ctx, NULL);
            dec->codec_flushed = true;
            continue;
        }

        if (dec->pkt->stream_index == dec->stream_idx) {
            int send_ret = avcodec_send_packet(dec->codec_ctx, dec->pkt);
            av_packet_unref(dec->pkt);
            if (send_ret < 0 && send_ret != AVERROR(EAGAIN)) {
                continue;
            }
        } else {
            av_packet_unref(dec->pkt);
        }
    }

    if (atomic_load_explicit(&dec->aborted, memory_order_acquire)) {
        if (out_frames_read) *out_frames_read = 0;
        if (out_eof) *out_eof = true;
        return 0;
    }

    if (hit_range_end) {
        dec->swr_flushed = true;
    }

    int32_t avail = dec->staging_write_frame - dec->staging_read_frame;
    int32_t to_copy = avail < max_frames ? avail : max_frames;
    if (to_copy > 0) {
        memcpy(
            out_interleaved,
            dec->staging + (size_t)dec->staging_read_frame * (size_t)dec->out_channels,
            (size_t)to_copy * (size_t)dec->out_channels * sizeof(float)
        );
        dec->staging_read_frame += to_copy;
    }

    if (out_frames_read) *out_frames_read = to_copy;
    if (out_eof) {
        *out_eof = dec->swr_flushed && (dec->staging_read_frame >= dec->staging_write_frame);
    }
    return 0;
}

int sonora_decoder_seek(
    sonora_decoder_t *dec,
    double relative_seconds,
    char *err_buf,
    size_t err_buf_len
) {
    if (!dec) {
        write_err(err_buf, err_buf_len, "Decoder is null");
        return AVERROR(EINVAL);
    }
    if (atomic_load_explicit(&dec->aborted, memory_order_acquire)) {
        write_err(err_buf, err_buf_len, "Decoder aborted");
        return AVERROR_EXIT;
    }
    if (relative_seconds < 0.0) relative_seconds = 0.0;
    double abs_sec = dec->range_start + relative_seconds;
    if (dec->range_end > 0.0 && abs_sec > dec->range_end) {
        abs_sec = dec->range_end;
    }

    int ret = perform_seek_internal(dec, abs_sec);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "Seek failed", ret);
    }
    return ret;
}

void sonora_decoder_abort(sonora_decoder_t *dec) {
    if (!dec) return;
    atomic_store_explicit(&dec->aborted, true, memory_order_release);
}

void sonora_decoder_close(sonora_decoder_t *dec) {
    if (!dec) return;
    atomic_store_explicit(&dec->aborted, true, memory_order_release);
    if (dec->pkt) av_packet_free(&dec->pkt);
    if (dec->frame) av_frame_free(&dec->frame);
    if (dec->swr_ctx) swr_free(&dec->swr_ctx);
    if (dec->codec_ctx) avcodec_free_context(&dec->codec_ctx);
    if (dec->fmt_ctx) avformat_close_input(&dec->fmt_ctx);
    close_fd_avio(&dec->custom_avio, &dec->fd_io);
    if (dec->staging) free(dec->staging);
    free(dec);
}

// MARK: - Metadata Probe

static const char *lookup_tag(AVDictionary *d1, AVDictionary *d2, const char *key) {
    if (d1) {
        AVDictionaryEntry *e = av_dict_get(d1, key, NULL, AV_DICT_IGNORE_SUFFIX);
        if (e && e->value && e->value[0] != '\0') return e->value;
    }
    if (d2) {
        AVDictionaryEntry *e = av_dict_get(d2, key, NULL, AV_DICT_IGNORE_SUFFIX);
        if (e && e->value && e->value[0] != '\0') return e->value;
    }
    return NULL;
}

static const char *lookup_lyrics_tag(AVDictionary *d1, AVDictionary *d2) {
    const char *keys[] = {"lyrics", "LYRICS", "unsyncedlyrics", "USLT", "lyrics-eng", "lyrics-chi", "lyrics-zho", NULL};
    for (int i = 0; keys[i] != NULL; ++i) {
        const char *val = lookup_tag(d1, d2, keys[i]);
        if (val) return val;
    }
    AVDictionary *dicts[2] = {d1, d2};
    for (int idx = 0; idx < 2; ++idx) {
        if (!dicts[idx]) continue;
        AVDictionaryEntry *e = NULL;
        while ((e = av_dict_get(dicts[idx], "", e, AV_DICT_IGNORE_SUFFIX))) {
            if (e->key && strncasecmp(e->key, "lyrics", 6) == 0 && e->value && e->value[0] != '\0') {
                return e->value;
            }
        }
    }
    return NULL;
}

static int32_t parse_leading_int(const char *str) {
    if (!str) return 0;
    int val = atoi(str);
    return val > 0 ? (int32_t)val : 0;
}

static int extract_metadata_from_open_ctx(
    AVFormatContext *fmt,
    sonora_metadata_t *out_meta,
    char *err_buf,
    size_t err_buf_len
) {
    int ret = avformat_find_stream_info(fmt, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_find_stream_info failed", ret);
        return ret;
    }

    const AVCodec *codec = NULL;
    int audio_idx = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
    AVStream *audio_st = audio_idx >= 0 ? fmt->streams[audio_idx] : NULL;
    AVDictionary *fmt_meta = fmt->metadata;
    AVDictionary *st_meta = audio_st ? audio_st->metadata : NULL;

    out_meta->title = dup_cstr(lookup_tag(st_meta, fmt_meta, "title"));
    out_meta->artist = dup_cstr(lookup_tag(st_meta, fmt_meta, "artist"));
    out_meta->album = dup_cstr(lookup_tag(st_meta, fmt_meta, "album"));
    out_meta->album_artist = dup_cstr(lookup_tag(st_meta, fmt_meta, "album_artist"));
    out_meta->genre = dup_cstr(lookup_tag(st_meta, fmt_meta, "genre"));
    out_meta->date = dup_cstr(lookup_tag(st_meta, fmt_meta, "date"));
    out_meta->track_number = parse_leading_int(lookup_tag(st_meta, fmt_meta, "track"));
    out_meta->disc_number = parse_leading_int(lookup_tag(st_meta, fmt_meta, "disc"));
    out_meta->lyrics = dup_cstr(lookup_lyrics_tag(st_meta, fmt_meta));

    if (fmt->duration != AV_NOPTS_VALUE && fmt->duration > 0) {
        out_meta->duration_seconds = (double)fmt->duration / (double)AV_TIME_BASE;
    }

    if (audio_st) {
        AVCodecParameters *par = audio_st->codecpar;
        bool dsd = is_dsd_codec(par->codec_id);
        out_meta->sample_rate = dsd ? (par->sample_rate * 8) : par->sample_rate;
        out_meta->channels = par->ch_layout.nb_channels;
        out_meta->bit_depth = dsd ? 1 : detect_bit_depth(par, NULL);
        if (out_meta->bit_depth == 0) {
            const AVCodecDescriptor *desc = avcodec_descriptor_get(par->codec_id);
            if (desc && (desc->props & AV_CODEC_PROP_LOSSLESS)) {
                int fmt_bytes = av_get_bytes_per_sample((enum AVSampleFormat)par->format);
                if (fmt_bytes > 0) out_meta->bit_depth = fmt_bytes * 8;
            }
        }
        int64_t br = par->bit_rate > 0 ? par->bit_rate : fmt->bit_rate;
        out_meta->bitrate_kbps = br > 0 ? (int32_t)(br / 1000) : 0;
        const char *cname = codec && codec->name ? codec->name : avcodec_get_name(par->codec_id);
        out_meta->codec_name = dup_cstr(cname);
        if (out_meta->duration_seconds <= 0 && audio_st->duration != AV_NOPTS_VALUE && audio_st->duration > 0) {
            out_meta->duration_seconds = (double)audio_st->duration * av_q2d(audio_st->time_base);
        }
    }

    for (unsigned int i = 0; i < fmt->nb_streams; ++i) {
        AVStream *st = fmt->streams[i];
        if ((st->disposition & AV_DISPOSITION_ATTACHED_PIC) && st->attached_pic.size > 0 && st->attached_pic.data) {
            out_meta->artwork_data = (uint8_t *)malloc((size_t)st->attached_pic.size);
            if (out_meta->artwork_data) {
                memcpy(out_meta->artwork_data, st->attached_pic.data, (size_t)st->attached_pic.size);
                out_meta->artwork_size = (size_t)st->attached_pic.size;
            }
            break;
        }
    }
    return 0;
}

int sonora_probe_metadata(
    const char *path,
    sonora_metadata_t *out_meta,
    char *err_buf,
    size_t err_buf_len
) {
    if (!path || !out_meta) {
        write_err(err_buf, err_buf_len, "Invalid argument");
        return AVERROR(EINVAL);
    }
    memset(out_meta, 0, sizeof(*out_meta));

    AVFormatContext *fmt = NULL;
    int ret = avformat_open_input(&fmt, path, NULL, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_open_input failed", ret);
        return ret;
    }

    ret = extract_metadata_from_open_ctx(fmt, out_meta, err_buf, err_buf_len);
    avformat_close_input(&fmt);
    if (ret < 0) {
        sonora_metadata_free(out_meta);
    }
    return ret;
}

int sonora_probe_metadata_fd(
    int fd,
    const char *filename_hint,
    sonora_metadata_t *out_meta,
    char *err_buf,
    size_t err_buf_len
) {
    if (fd < 0 || !out_meta) {
        write_err(err_buf, err_buf_len, "Invalid argument");
        return AVERROR(EINVAL);
    }
    memset(out_meta, 0, sizeof(*out_meta));

    AVFormatContext *fmt = avformat_alloc_context();
    if (!fmt) {
        write_err(err_buf, err_buf_len, "avformat_alloc_context failed");
        return AVERROR(ENOMEM);
    }

    sonora_fd_io_t *io = NULL;
    AVIOContext *avio = NULL;
    int ret = open_fd_avio(fd, fmt, &io, &avio, err_buf, err_buf_len);
    if (ret < 0) {
        avformat_free_context(fmt);
        return ret;
    }

    ret = avformat_open_input(&fmt, filename_hint ? filename_hint : "", NULL, NULL);
    if (ret < 0) {
        write_av_err(err_buf, err_buf_len, "avformat_open_input failed", ret);
        avformat_close_input(&fmt);
        close_fd_avio(&avio, &io);
        return ret;
    }

    ret = extract_metadata_from_open_ctx(fmt, out_meta, err_buf, err_buf_len);
    avformat_close_input(&fmt);
    close_fd_avio(&avio, &io);
    if (ret < 0) {
        sonora_metadata_free(out_meta);
    }
    return ret;
}

void sonora_metadata_free(sonora_metadata_t *meta) {
    if (!meta) return;
    free(meta->title);
    free(meta->artist);
    free(meta->album);
    free(meta->album_artist);
    free(meta->genre);
    free(meta->date);
    free(meta->lyrics);
    free(meta->codec_name);
    free(meta->artwork_data);
    memset(meta, 0, sizeof(*meta));
}

// MARK: - Lock-Free SPSC Ring Buffer

struct sonora_ringbuf {
    float *buffer;
    size_t capacity;
    size_t mask;
    _Atomic uint64_t read_idx;
    _Atomic uint64_t write_idx;
};

static size_t next_power_of_two(size_t v) {
    size_t p = 1024;
    while (p < v) {
        p <<= 1;
    }
    return p;
}

sonora_ringbuf_t *sonora_ringbuf_create(size_t min_capacity_floats) {
    sonora_ringbuf_t *rb = (sonora_ringbuf_t *)calloc(1, sizeof(sonora_ringbuf_t));
    if (!rb) return NULL;
    size_t cap = next_power_of_two(min_capacity_floats);
    rb->buffer = (float *)calloc(cap, sizeof(float));
    if (!rb->buffer) {
        free(rb);
        return NULL;
    }
    rb->capacity = cap;
    rb->mask = cap - 1;
    atomic_init(&rb->read_idx, 0);
    atomic_init(&rb->write_idx, 0);
    return rb;
}

void sonora_ringbuf_destroy(sonora_ringbuf_t *rb) {
    if (!rb) return;
    free(rb->buffer);
    free(rb);
}

void sonora_ringbuf_reset(sonora_ringbuf_t *rb) {
    if (!rb) return;
    uint64_t w = atomic_load_explicit(&rb->write_idx, memory_order_acquire);
    atomic_store_explicit(&rb->read_idx, w, memory_order_release);
}

size_t sonora_ringbuf_available_read(const sonora_ringbuf_t *rb) {
    if (!rb) return 0;
    uint64_t w = atomic_load_explicit(&rb->write_idx, memory_order_acquire);
    uint64_t r = atomic_load_explicit(&rb->read_idx, memory_order_acquire);
    return (size_t)(w - r);
}

size_t sonora_ringbuf_available_write(const sonora_ringbuf_t *rb) {
    if (!rb) return 0;
    return rb->capacity - sonora_ringbuf_available_read(rb);
}

size_t sonora_ringbuf_write(sonora_ringbuf_t *rb, const float *data, size_t count) {
    if (!rb || !data || count == 0) return 0;
    uint64_t r = atomic_load_explicit(&rb->read_idx, memory_order_acquire);
    uint64_t w = atomic_load_explicit(&rb->write_idx, memory_order_relaxed);
    size_t avail = rb->capacity - (size_t)(w - r);
    size_t to_write = count < avail ? count : avail;
    if (to_write == 0) return 0;

    size_t start = (size_t)(w & rb->mask);
    size_t first_chunk = rb->capacity - start;
    if (first_chunk > to_write) first_chunk = to_write;

    memcpy(rb->buffer + start, data, first_chunk * sizeof(float));
    if (to_write > first_chunk) {
        memcpy(rb->buffer, data + first_chunk, (to_write - first_chunk) * sizeof(float));
    }

    atomic_store_explicit(&rb->write_idx, w + to_write, memory_order_release);
    return to_write;
}

size_t sonora_ringbuf_read(sonora_ringbuf_t *rb, float *out, size_t count) {
    if (!rb || !out || count == 0) return 0;
    uint64_t w = atomic_load_explicit(&rb->write_idx, memory_order_acquire);
    uint64_t r = atomic_load_explicit(&rb->read_idx, memory_order_relaxed);
    size_t avail = (size_t)(w - r);
    size_t to_read = count < avail ? count : avail;
    if (to_read == 0) return 0;

    size_t start = (size_t)(r & rb->mask);
    size_t first_chunk = rb->capacity - start;
    if (first_chunk > to_read) first_chunk = to_read;

    memcpy(out, rb->buffer + start, first_chunk * sizeof(float));
    if (to_read > first_chunk) {
        memcpy(out + first_chunk, rb->buffer, (to_read - first_chunk) * sizeof(float));
    }

    atomic_store_explicit(&rb->read_idx, r + to_read, memory_order_release);
    return to_read;
}
