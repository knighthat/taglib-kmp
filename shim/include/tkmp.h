/*
 * tkmp: a small C ABI over TagLib, used by every Kotlin binding (JNI, cinterop).
 *
 * - All strings are UTF-8.
 * - Pointers returned by getters are owned by the handle and stay valid until
 *   the next call on the same handle.
 * - A handle is not thread-safe.
 * - No C++ exception crosses this boundary.
 */
#ifndef TKMP_H
#define TKMP_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct tkmp_file tkmp_file;

enum {
    TKMP_OK = 0,
    TKMP_ERR_IO = 1,
    TKMP_ERR_UNSUPPORTED = 2,
    TKMP_ERR_CORRUPT = 3,
    TKMP_ERR_READONLY = 4,
    TKMP_ERR_ARGUMENT = 5,
    TKMP_ERR_UNKNOWN = 6,
    TKMP_ERR_NOT_FOUND = 7,     /* path does not exist */
    TKMP_ERR_ACCESS_DENIED = 8, /* not readable, or not writable when opened for writing */
    TKMP_ERR_IS_DIRECTORY = 9   /* path is a directory */
};

enum { TKMP_READ_FAST = 0, TKMP_READ_AVERAGE = 1, TKMP_READ_ACCURATE = 2 };

typedef struct {
    int32_t length_ms;
    int32_t bitrate_kbps;
    int32_t sample_rate;
    int32_t channels;
} tkmp_audio_properties;

/* Open. On failure returns NULL and stores a TKMP_ERR_* in *err.
 *
 * Paths are checked before TagLib sees them (existence, directory, read and write access).
 * Content TagLib cannot read is TKMP_ERR_CORRUPT when the file name has an extension of a
 * supported format (it claims to be one), otherwise TKMP_ERR_UNSUPPORTED. */
tkmp_file *tkmp_open_path(const char *utf8_path, int read_only, int read_style, int *err);
tkmp_file *tkmp_open_fd(int fd, int read_only, int read_style, int *err); /* dup()s the fd; POSIX only */
/* Copies the data. `name_hint` (UTF-8, may be NULL) is a file name used only for its extension,
 * which some formats (tracker modules) need because they cannot be detected from content. */
tkmp_file *tkmp_open_bytes(const uint8_t *data, size_t len, const char *name_hint, int read_style,
                           int *err);
void tkmp_close(tkmp_file *f);

/* Returns TKMP_OK or a TKMP_ERR_*. */
int tkmp_save(tkmp_file *f);

/* Current content of a byte-backed file (NULL for other files). */
const uint8_t *tkmp_bytes(tkmp_file *f, size_t *len);

/* Returns TKMP_OK, or TKMP_ERR_UNSUPPORTED when the file has no audio properties. */
int tkmp_audio_props(tkmp_file *f, tkmp_audio_properties *out);

/* Tag properties. tkmp_prop_key_count() (re)loads the map. */
size_t tkmp_prop_key_count(tkmp_file *f);
const char *tkmp_prop_key(tkmp_file *f, size_t i);
size_t tkmp_prop_value_count(tkmp_file *f, size_t key_index);
const char *tkmp_prop_value(tkmp_file *f, size_t key_index, size_t value_index);
/* Replaces all properties. Returns the number of rejected keys (>= 0), or -TKMP_ERR_*. */
int tkmp_prop_set_all(tkmp_file *f, size_t n, const char *const *keys,
                      const size_t *value_counts, const char *const *values);
const char *tkmp_prop_rejected(tkmp_file *f, size_t i);

/* Pictures. tkmp_picture_count() (re)loads them. */
size_t tkmp_picture_count(tkmp_file *f);
const uint8_t *tkmp_picture_data(tkmp_file *f, size_t i, size_t *len);
const char *tkmp_picture_mime(tkmp_file *f, size_t i);
const char *tkmp_picture_description(tkmp_file *f, size_t i);
const char *tkmp_picture_type(tkmp_file *f, size_t i);
int tkmp_picture_set_all(tkmp_file *f, size_t n, const uint8_t *const *data, const size_t *lens,
                         const char *const *mimes, const char *const *descs,
                         const char *const *types);

const char *tkmp_taglib_version(void);

#ifdef __cplusplus
}
#endif

#endif
