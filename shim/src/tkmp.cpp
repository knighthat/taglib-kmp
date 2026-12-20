#include "tkmp.h"

#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include <cerrno>
#include <sys/stat.h>

#ifdef _WIN32
#include <io.h>
#else
#include <unistd.h>
#endif

#include <fileref.h>
#include <taglib.h>
#include <tbytevectorstream.h>
#include <tfilestream.h>
#include <tlist.h>
#include <tpropertymap.h>
#include <tstringlist.h>
#include <tvariant.h>

using namespace TagLib;

namespace {

struct Picture {
    std::string data, mime, description, type;
};

// A ByteVectorStream that reports a file name, so TagLib can detect formats by extension.
class NamedByteVectorStream : public ByteVectorStream {
public:
    NamedByteVectorStream(const ByteVector &data, const String &name)
        : ByteVectorStream(data), name_(name) {}

    FileName name() const override {
#ifdef _WIN32
        return FileName(wide_.c_str());
#else
        return FileName(utf8_.c_str());
#endif
    }

    void setName() {
        utf8_ = name_.to8Bit(true);
#ifdef _WIN32
        wide_ = name_.toWString();
#endif
    }

private:
    String name_;
    std::string utf8_;
#ifdef _WIN32
    std::wstring wide_;
#endif
};

}  // namespace

struct tkmp_file {
    // Declaration order matters: `ref` does not own the stream and must die first.
    std::unique_ptr<IOStream> stream;
    std::unique_ptr<FileRef> ref;
    ByteVectorStream *byteStream = nullptr;  // non-null for byte-backed files
    bool readOnly = false;

    std::vector<std::string> keys;
    std::vector<std::vector<std::string>> values;
    std::vector<std::string> rejected;
    std::vector<Picture> pictures;
};

namespace {

AudioProperties::ReadStyle toStyle(int style) {
    switch (style) {
        case TKMP_READ_FAST: return AudioProperties::Fast;
        case TKMP_READ_ACCURATE: return AudioProperties::Accurate;
        default: return AudioProperties::Average;
    }
}

std::string utf8(const String &s) { return s.to8Bit(true); }

String fromUtf8(const char *s) { return String(s ? s : "", String::UTF8); }

// True if `name` ends in an extension of a format TagLib supports.
bool hasKnownExtension(const std::string &name) {
    const size_t dot = name.rfind('.');
    if (dot == std::string::npos) return false;
    const String ext = String(name.substr(dot + 1), String::UTF8).upper();
    for (const String &known : FileRef::defaultFileExtensions()) {
        if (known.upper() == ext) return true;
    }
    return false;
}

// Checks a path before TagLib opens it. TagLib would otherwise report every problem as
// "cannot open", and silently fall back to read-only when write access is missing.
int checkPath(const char *path, bool readOnly) {
#ifdef _WIN32
    const String wide = fromUtf8(path);
    const wchar_t *p = wide.toCWString();
    struct _stat st;
    if (_wstat(p, &st) != 0) {
        return errno == ENOENT || errno == ENOTDIR ? TKMP_ERR_NOT_FOUND
               : errno == EACCES                   ? TKMP_ERR_ACCESS_DENIED
                                                   : TKMP_ERR_IO;
    }
    if (st.st_mode & _S_IFDIR) return TKMP_ERR_IS_DIRECTORY;
    if (_waccess(p, 4) != 0) return TKMP_ERR_ACCESS_DENIED;
    if (!readOnly && _waccess(p, 2) != 0) return TKMP_ERR_ACCESS_DENIED;
#else
    struct stat st;
    if (stat(path, &st) != 0) {
        return errno == ENOENT || errno == ENOTDIR ? TKMP_ERR_NOT_FOUND
               : errno == EACCES                   ? TKMP_ERR_ACCESS_DENIED
                                                   : TKMP_ERR_IO;
    }
    if (S_ISDIR(st.st_mode)) return TKMP_ERR_IS_DIRECTORY;
    if (access(path, R_OK) != 0) return TKMP_ERR_ACCESS_DENIED;
    if (!readOnly && access(path, W_OK) != 0) return TKMP_ERR_ACCESS_DENIED;
#endif
    return TKMP_OK;
}

// `name` is the file name used for the "claims to be a supported format" check; may be empty.
tkmp_file *finishOpen(std::unique_ptr<tkmp_file> f, const std::string &name, int style, int *err) {
    auto set = [&](int code) { if (err) *err = code; };
    if (!f->stream->isOpen()) {
        set(TKMP_ERR_IO);
        return nullptr;
    }
    f->ref.reset(new FileRef(f->stream.get(), true, toStyle(style)));
    if (f->ref->isNull()) {
        set(hasKnownExtension(name) ? TKMP_ERR_CORRUPT : TKMP_ERR_UNSUPPORTED);
        return nullptr;
    }
    f->stream->seek(0);
    set(TKMP_OK);
    return f.release();
}

}  // namespace

extern "C" {

tkmp_file *tkmp_open_path(const char *path, int read_only, int style, int *err) {
    try {
        if (!path) { if (err) *err = TKMP_ERR_ARGUMENT; return nullptr; }
        if (int bad = checkPath(path, read_only != 0)) { if (err) *err = bad; return nullptr; }
        std::unique_ptr<tkmp_file> f(new tkmp_file);
        f->readOnly = read_only != 0;
#ifdef _WIN32
        const String wide = fromUtf8(path);  // FileName is a wide string on Windows
        f->stream.reset(new FileStream(wide.toCWString(), f->readOnly));
#else
        f->stream.reset(new FileStream(path, f->readOnly));
#endif
        return finishOpen(std::move(f), path, style, err);
    } catch (...) {
        if (err) *err = TKMP_ERR_UNKNOWN;
        return nullptr;
    }
}

tkmp_file *tkmp_open_fd(int fd, int read_only, int style, int *err) {
#ifdef _WIN32
    (void)fd; (void)read_only; (void)style;
    if (err) *err = TKMP_ERR_ARGUMENT;
    return nullptr;
#else
    try {
        int copy = fd < 0 ? -1 : dup(fd);  // FileStream takes ownership of its fd
        if (copy < 0) { if (err) *err = TKMP_ERR_ARGUMENT; return nullptr; }
        std::unique_ptr<tkmp_file> f(new tkmp_file);
        f->readOnly = read_only != 0;
        f->stream.reset(new FileStream(copy, f->readOnly));
        return finishOpen(std::move(f), std::string(), style, err);
    } catch (...) {
        if (err) *err = TKMP_ERR_UNKNOWN;
        return nullptr;
    }
#endif
}

tkmp_file *tkmp_open_bytes(const uint8_t *data, size_t len, const char *name_hint, int style,
                           int *err) {
    try {
        if (!data && len) { if (err) *err = TKMP_ERR_ARGUMENT; return nullptr; }
        std::unique_ptr<tkmp_file> f(new tkmp_file);
        auto *s = new NamedByteVectorStream(
            ByteVector(reinterpret_cast<const char *>(data), static_cast<unsigned int>(len)),
            fromUtf8(name_hint));
        s->setName();
        f->stream.reset(s);
        f->byteStream = s;
        return finishOpen(std::move(f), name_hint ? name_hint : "", style, err);
    } catch (...) {
        if (err) *err = TKMP_ERR_UNKNOWN;
        return nullptr;
    }
}

void tkmp_close(tkmp_file *f) { delete f; }

int tkmp_save(tkmp_file *f) {
    if (!f) return TKMP_ERR_ARGUMENT;
    if (f->readOnly) return TKMP_ERR_READONLY;
    try {
        return f->ref->save() ? TKMP_OK : TKMP_ERR_IO;
    } catch (...) {
        return TKMP_ERR_UNKNOWN;
    }
}

const uint8_t *tkmp_bytes(tkmp_file *f, size_t *len) {
    if (!f || !f->byteStream) { if (len) *len = 0; return nullptr; }
    ByteVector *v = f->byteStream->data();
    if (len) *len = v->size();
    return reinterpret_cast<const uint8_t *>(v->data());
}

int tkmp_audio_props(tkmp_file *f, tkmp_audio_properties *out) {
    if (!f || !out) return TKMP_ERR_ARGUMENT;
    const AudioProperties *p = f->ref->audioProperties();
    if (!p) return TKMP_ERR_UNSUPPORTED;
    out->length_ms = p->lengthInMilliseconds();
    out->bitrate_kbps = p->bitrate();
    out->sample_rate = p->sampleRate();
    out->channels = p->channels();
    return TKMP_OK;
}

size_t tkmp_prop_key_count(tkmp_file *f) {
    if (!f) return 0;
    try {
        f->keys.clear();
        f->values.clear();
        const PropertyMap map = f->ref->properties();
        for (const auto &entry : map) {
            f->keys.push_back(utf8(entry.first));
            std::vector<std::string> vs;
            for (const auto &v : entry.second) vs.push_back(utf8(v));
            f->values.push_back(std::move(vs));
        }
    } catch (...) {
        f->keys.clear();
        f->values.clear();
    }
    return f->keys.size();
}

const char *tkmp_prop_key(tkmp_file *f, size_t i) {
    return f && i < f->keys.size() ? f->keys[i].c_str() : nullptr;
}

size_t tkmp_prop_value_count(tkmp_file *f, size_t k) {
    return f && k < f->values.size() ? f->values[k].size() : 0;
}

const char *tkmp_prop_value(tkmp_file *f, size_t k, size_t i) {
    return f && k < f->values.size() && i < f->values[k].size() ? f->values[k][i].c_str() : nullptr;
}

int tkmp_prop_set_all(tkmp_file *f, size_t n, const char *const *keys,
                      const size_t *value_counts, const char *const *values) {
    if (!f) return -TKMP_ERR_ARGUMENT;
    if (f->readOnly) return -TKMP_ERR_READONLY;
    try {
        PropertyMap map;
        size_t v = 0;
        for (size_t i = 0; i < n; i++) {
            StringList list;
            for (size_t j = 0; j < value_counts[i]; j++) list.append(fromUtf8(values[v++]));
            map.replace(fromUtf8(keys[i]).upper(), list);
        }
        const PropertyMap rejected = f->ref->setProperties(map);
        f->rejected.clear();
        for (const auto &entry : rejected) f->rejected.push_back(utf8(entry.first));
        return static_cast<int>(f->rejected.size());
    } catch (...) {
        return -TKMP_ERR_UNKNOWN;
    }
}

const char *tkmp_prop_rejected(tkmp_file *f, size_t i) {
    return f && i < f->rejected.size() ? f->rejected[i].c_str() : nullptr;
}

size_t tkmp_picture_count(tkmp_file *f) {
    if (!f) return 0;
    f->pictures.clear();
    try {
        for (const VariantMap &m : f->ref->complexProperties("PICTURE")) {
            Picture p;
            auto get = [&](const char *key) -> Variant {
                auto it = m.find(key);
                return it == m.end() ? Variant() : it->second;
            };
            const ByteVector bytes = get("data").toByteVector();
            p.data.assign(bytes.data(), bytes.size());
            p.mime = utf8(get("mimeType").toString());
            p.description = utf8(get("description").toString());
            p.type = utf8(get("pictureType").toString());
            f->pictures.push_back(std::move(p));
        }
    } catch (...) {
        f->pictures.clear();
    }
    return f->pictures.size();
}

const uint8_t *tkmp_picture_data(tkmp_file *f, size_t i, size_t *len) {
    if (!f || i >= f->pictures.size()) { if (len) *len = 0; return nullptr; }
    if (len) *len = f->pictures[i].data.size();
    return reinterpret_cast<const uint8_t *>(f->pictures[i].data.data());
}

const char *tkmp_picture_mime(tkmp_file *f, size_t i) {
    return f && i < f->pictures.size() ? f->pictures[i].mime.c_str() : nullptr;
}
const char *tkmp_picture_description(tkmp_file *f, size_t i) {
    return f && i < f->pictures.size() ? f->pictures[i].description.c_str() : nullptr;
}
const char *tkmp_picture_type(tkmp_file *f, size_t i) {
    return f && i < f->pictures.size() ? f->pictures[i].type.c_str() : nullptr;
}

int tkmp_picture_set_all(tkmp_file *f, size_t n, const uint8_t *const *data, const size_t *lens,
                         const char *const *mimes, const char *const *descs,
                         const char *const *types) {
    if (!f) return TKMP_ERR_ARGUMENT;
    if (f->readOnly) return TKMP_ERR_READONLY;
    try {
        List<VariantMap> list;
        for (size_t i = 0; i < n; i++) {
            VariantMap m;
            m.insert("data", Variant(ByteVector(reinterpret_cast<const char *>(data[i]),
                                                static_cast<unsigned int>(lens[i]))));
            m.insert("mimeType", Variant(fromUtf8(mimes[i])));
            m.insert("description", Variant(fromUtf8(descs[i])));
            m.insert("pictureType", Variant(fromUtf8(types[i])));
            list.append(m);
        }
        return f->ref->setComplexProperties("PICTURE", list) ? TKMP_OK : TKMP_ERR_UNSUPPORTED;
    } catch (...) {
        return TKMP_ERR_UNKNOWN;
    }
}

const char *tkmp_taglib_version(void) {
    static const std::string v = std::to_string(TAGLIB_MAJOR_VERSION) + "." +
                                 std::to_string(TAGLIB_MINOR_VERSION) + "." +
                                 std::to_string(TAGLIB_PATCH_VERSION);
    return v.c_str();
}

}  // extern "C"
