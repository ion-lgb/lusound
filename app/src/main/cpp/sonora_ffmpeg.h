#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct sonora_decoder sonora_decoder_t;
typedef struct sonora_ringbuf sonora_ringbuf_t;

typedef struct sonora_stream_info {
    double duration_seconds;
    int32_t source_sample_rate;
    int32_t output_sample_rate;
    int32_t source_channels;
    int32_t output_channels;
    int32_t bit_depth;
    int32_t bitrate_kbps;
    char codec_name[64];
    bool is_dsd;
    bool is_lossless;
} sonora_stream_info_t;

typedef struct sonora_metadata {
    char *title;
    char *artist;
    char *album;
    char *album_artist;
    char *genre;
    char *date;
    int32_t track_number;
    int32_t disc_number;
    char *lyrics;
    char *codec_name;
    double duration_seconds;
    int32_t sample_rate;
    int32_t bit_depth;
    int32_t bitrate_kbps;
    int32_t channels;
    uint8_t *artwork_data;
    size_t artwork_size;
} sonora_metadata_t;

const char *sonora_ffmpeg_version_string(void);

// Decoder lifecycle & streaming
sonora_decoder_t *sonora_decoder_open(
    const char *url,
    const char *headers_crlf,
    double range_start,
    double range_end,
    int32_t target_sample_rate,
    sonora_stream_info_t *out_info,
    char *err_buf,
    size_t err_buf_len
);

sonora_decoder_t *sonora_decoder_open_fd(
    int fd,
    const char *filename_hint,
    double range_start,
    double range_end,
    int32_t target_sample_rate,
    sonora_stream_info_t *out_info,
    char *err_buf,
    size_t err_buf_len
);

int sonora_decoder_read_pcm(
    sonora_decoder_t *dec,
    float *out_interleaved,
    int32_t max_frames,
    int32_t *out_frames_read,
    bool *out_eof
);

int sonora_decoder_seek(
    sonora_decoder_t *dec,
    double relative_seconds,
    char *err_buf,
    size_t err_buf_len
);

void sonora_decoder_abort(sonora_decoder_t *dec);
void sonora_decoder_close(sonora_decoder_t *dec);

// Metadata & embedded artwork probe
int sonora_probe_metadata(
    const char *path,
    sonora_metadata_t *out_meta,
    char *err_buf,
    size_t err_buf_len
);

int sonora_probe_metadata_fd(
    int fd,
    const char *filename_hint,
    sonora_metadata_t *out_meta,
    char *err_buf,
    size_t err_buf_len
);

void sonora_metadata_free(sonora_metadata_t *meta);

// Lock-free Single-Producer Single-Consumer Float32 Ring Buffer
sonora_ringbuf_t *sonora_ringbuf_create(size_t min_capacity_floats);
void sonora_ringbuf_destroy(sonora_ringbuf_t *rb);
// Writer-side only: caller must pause/guard the reader before calling reset.
void sonora_ringbuf_reset(sonora_ringbuf_t *rb);
size_t sonora_ringbuf_available_read(const sonora_ringbuf_t *rb);
size_t sonora_ringbuf_available_write(const sonora_ringbuf_t *rb);
size_t sonora_ringbuf_write(sonora_ringbuf_t *rb, const float *data, size_t count);
size_t sonora_ringbuf_read(sonora_ringbuf_t *rb, float *out, size_t count);

#ifdef __cplusplus
}
#endif
