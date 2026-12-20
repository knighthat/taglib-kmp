// JNI glue for me.knighthat.taglib.internal.Jni.
// Strings cross the boundary as UTF-8 byte arrays: JNI's "modified UTF-8" mangles
// supplementary characters and NUL.
#include <jni.h>

#include <cstring>
#include <string>
#include <vector>

#include "tkmp.h"

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_me_knighthat_taglib_internal_Jni_##name

namespace {

tkmp_file *F(jlong h) { return reinterpret_cast<tkmp_file *>(h); }

std::string str(JNIEnv *env, jbyteArray a) {
    if (!a) return std::string();
    jsize n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    if (n) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray bytes(JNIEnv *env, const void *p, size_t n) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(n));
    if (a && n) env->SetByteArrayRegion(a, 0, static_cast<jsize>(n), static_cast<const jbyte *>(p));
    return a;
}

jbyteArray text(JNIEnv *env, const char *s) { return s ? bytes(env, s, strlen(s)) : nullptr; }

jobjectArray byteArrayArray(JNIEnv *env, jsize n) {
    jclass cls = env->FindClass("[B");
    jobjectArray out = env->NewObjectArray(n, cls, nullptr);
    env->DeleteLocalRef(cls);
    return out;
}

void put(JNIEnv *env, jobjectArray arr, jsize i, jbyteArray v) {
    env->SetObjectArrayElement(arr, i, v);
    env->DeleteLocalRef(v);
}

std::vector<std::string> strings(JNIEnv *env, jobjectArray arr) {
    std::vector<std::string> out;
    jsize n = arr ? env->GetArrayLength(arr) : 0;
    for (jsize i = 0; i < n; i++) {
        jbyteArray e = static_cast<jbyteArray>(env->GetObjectArrayElement(arr, i));
        out.push_back(str(env, e));
        env->DeleteLocalRef(e);
    }
    return out;
}

}  // namespace

// open(kind: Int, path: ByteArray?, fd: Int, bytes: ByteArray?, readOnly: Boolean, style: Int, err: IntArray): Long
JNI(jlong, open)(JNIEnv *env, jclass, jint kind, jbyteArray path, jint fd, jbyteArray data,
                jboolean readOnly, jint style, jintArray errOut) {
    int err = TKMP_OK;
    tkmp_file *f = nullptr;
    if (kind == 0) {
        std::string p = str(env, path);
        f = tkmp_open_path(p.c_str(), readOnly, style, &err);
    } else if (kind == 1) {
        f = tkmp_open_fd(fd, readOnly, style, &err);
    } else {
        std::string d = str(env, data);
        std::string hint = str(env, path);  // optional file name, used for its extension
        f = tkmp_open_bytes(reinterpret_cast<const uint8_t *>(d.data()), d.size(), hint.c_str(),
                            style, &err);
    }
    jint e = err;
    env->SetIntArrayRegion(errOut, 0, 1, &e);
    return reinterpret_cast<jlong>(f);
}

JNI(void, close)(JNIEnv *, jclass, jlong h) { tkmp_close(F(h)); }

JNI(jint, save)(JNIEnv *, jclass, jlong h) { return tkmp_save(F(h)); }

JNI(jbyteArray, bytes)(JNIEnv *env, jclass, jlong h) {
    size_t n = 0;
    const uint8_t *p = tkmp_bytes(F(h), &n);
    return p ? bytes(env, p, n) : nullptr;
}

JNI(jintArray, audioProps)(JNIEnv *env, jclass, jlong h) {
    tkmp_audio_properties p;
    if (tkmp_audio_props(F(h), &p) != TKMP_OK) return nullptr;
    jint v[4] = {p.length_ms, p.bitrate_kbps, p.sample_rate, p.channels};
    jintArray a = env->NewIntArray(4);
    if (a) env->SetIntArrayRegion(a, 0, 4, v);
    return a;
}

// Flattened as [key, "<n>", v1..vn, key, "<n>", ...].
JNI(jobjectArray, properties)(JNIEnv *env, jclass, jlong h) {
    tkmp_file *f = F(h);
    size_t keys = tkmp_prop_key_count(f);
    std::vector<std::string> flat;
    for (size_t k = 0; k < keys; k++) {
        size_t n = tkmp_prop_value_count(f, k);
        flat.push_back(tkmp_prop_key(f, k));
        flat.push_back(std::to_string(n));
        for (size_t v = 0; v < n; v++) flat.push_back(tkmp_prop_value(f, k, v));
    }
    jobjectArray out = byteArrayArray(env, static_cast<jsize>(flat.size()));
    for (size_t i = 0; i < flat.size(); i++)
        put(env, out, static_cast<jsize>(i), bytes(env, flat[i].data(), flat[i].size()));
    return out;
}

// Returns the rejected keys, or null on error.
JNI(jobjectArray, setProperties)(JNIEnv *env, jclass, jlong h, jobjectArray flatArr) {
    std::vector<std::string> flat = strings(env, flatArr);
    std::vector<const char *> keys, values;
    std::vector<size_t> counts;
    for (size_t i = 0; i < flat.size();) {
        keys.push_back(flat[i].c_str());
        size_t n = static_cast<size_t>(std::stoul(flat[i + 1]));
        counts.push_back(n);
        for (size_t v = 0; v < n; v++) values.push_back(flat[i + 2 + v].c_str());
        i += 2 + n;
    }
    int rejected = tkmp_prop_set_all(F(h), keys.size(), keys.data(), counts.data(), values.data());
    if (rejected < 0) return nullptr;
    jobjectArray out = byteArrayArray(env, rejected);
    for (int i = 0; i < rejected; i++)
        put(env, out, i, text(env, tkmp_prop_rejected(F(h), static_cast<size_t>(i))));
    return out;
}

JNI(jint, pictureCount)(JNIEnv *, jclass, jlong h) {
    return static_cast<jint>(tkmp_picture_count(F(h)));
}

JNI(jbyteArray, pictureData)(JNIEnv *env, jclass, jlong h, jint i) {
    size_t n = 0;
    const uint8_t *p = tkmp_picture_data(F(h), static_cast<size_t>(i), &n);
    return p ? bytes(env, p, n) : bytes(env, "", 0);
}

// field: 0 = mime type, 1 = description, 2 = picture type
JNI(jbyteArray, pictureString)(JNIEnv *env, jclass, jlong h, jint i, jint field) {
    size_t idx = static_cast<size_t>(i);
    const char *s = field == 0   ? tkmp_picture_mime(F(h), idx)
                    : field == 1 ? tkmp_picture_description(F(h), idx)
                                 : tkmp_picture_type(F(h), idx);
    return text(env, s ? s : "");
}

JNI(jint, setPictures)(JNIEnv *env, jclass, jlong h, jobjectArray data, jobjectArray mimes,
                      jobjectArray descs, jobjectArray types) {
    std::vector<std::string> d = strings(env, data), m = strings(env, mimes),
                             s = strings(env, descs), t = strings(env, types);
    size_t n = d.size();
    std::vector<const uint8_t *> dp;
    std::vector<size_t> lens;
    std::vector<const char *> mp, sp, tp;
    for (size_t i = 0; i < n; i++) {
        dp.push_back(reinterpret_cast<const uint8_t *>(d[i].data()));
        lens.push_back(d[i].size());
        mp.push_back(m[i].c_str());
        sp.push_back(s[i].c_str());
        tp.push_back(t[i].c_str());
    }
    return tkmp_picture_set_all(F(h), n, dp.data(), lens.data(), mp.data(), sp.data(), tp.data());
}

JNI(jbyteArray, version)(JNIEnv *env, jclass) { return text(env, tkmp_taglib_version()); }
