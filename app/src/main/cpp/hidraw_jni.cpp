#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/hidraw.h>
#include <poll.h>
#include <stdint.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <vector>

extern "C" {

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeOpen(
    JNIEnv* env,
    jobject /* thiz */,
    jstring path
) {
    if (path == nullptr) return -EINVAL;
    const char* cPath = env->GetStringUTFChars(path, nullptr);
    if (cPath == nullptr) return -ENOMEM;

    int fd = open(cPath, O_RDWR | O_NONBLOCK | O_CLOEXEC);
    int err = (fd < 0) ? -errno : fd;
    env->ReleaseStringUTFChars(path, cPath);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeClose(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint fd
) {
    if (fd < 0) return -EBADF;
    int rc = close(fd);
    return (rc < 0) ? -errno : 0;
}

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeWrite(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd,
    jbyteArray data,
    jint length
) {
    if (fd < 0 || data == nullptr || length <= 0) return -EINVAL;
    jsize arrayLen = env->GetArrayLength(data);
    if (length > arrayLen) return -EINVAL;

    std::vector<uint8_t> buf(static_cast<size_t>(length));
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte*>(buf.data()));

    ssize_t written = write(fd, buf.data(), static_cast<size_t>(length));
    return (written < 0) ? -errno : static_cast<jint>(written);
}

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeReadPoll(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd,
    jbyteArray buffer,
    jint timeoutMs
) {
    if (fd < 0 || buffer == nullptr) return -EINVAL;
    jsize cap = env->GetArrayLength(buffer);
    if (cap <= 0) return -EINVAL;

    struct pollfd pfd{};
    pfd.fd = fd;
    pfd.events = POLLIN;

    int prc = poll(&pfd, 1, timeoutMs);
    if (prc == 0) {
        return 0; // timeout
    }
    if (prc < 0) {
        return (errno == EINTR) ? 0 : -errno;
    }
    if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
        return -ENODEV;
    }

    std::vector<uint8_t> tmp(static_cast<size_t>(cap));
    ssize_t n = read(fd, tmp.data(), static_cast<size_t>(cap));
    if (n < 0) {
        if (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) {
            return 0;
        }
        return -errno;
    }
    if (n > 0) {
        env->SetByteArrayRegion(buffer, 0, static_cast<jsize>(n), reinterpret_cast<const jbyte*>(tmp.data()));
    }
    return static_cast<jint>(n);
}

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeSendFeatureReport(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd,
    jbyteArray data,
    jint length
) {
    if (fd < 0 || data == nullptr || length <= 0) return -EINVAL;
    jsize arrayLen = env->GetArrayLength(data);
    if (length > arrayLen) return -EINVAL;

    std::vector<uint8_t> buf(static_cast<size_t>(length));
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte*>(buf.data()));

    int rc = ioctl(fd, HIDIOCSFEATURE(length), buf.data());
    return (rc < 0) ? -errno : rc;
}

JNIEXPORT jint JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeReceiveFeatureReport(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd,
    jbyteArray buffer,
    jint length
) {
    if (fd < 0 || buffer == nullptr || length <= 0) return -EINVAL;
    jsize cap = env->GetArrayLength(buffer);
    if (length > cap) return -EINVAL;

    std::vector<uint8_t> buf(static_cast<size_t>(length));
    // Caller must populate buf[0] with reportId (0x00 if unnumbered).
    env->GetByteArrayRegion(buffer, 0, 1, reinterpret_cast<jbyte*>(buf.data()));

    int rc = ioctl(fd, HIDIOCGFEATURE(length), buf.data());
    if (rc < 0) {
        return -errno;
    }
    jsize copyLen = (rc <= cap) ? static_cast<jsize>(rc) : cap;
    if (copyLen > 0) {
        env->SetByteArrayRegion(buffer, 0, copyLen, reinterpret_cast<const jbyte*>(buf.data()));
    }
    return rc;
}

JNIEXPORT jbyteArray JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeGetReportDescriptor(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd
) {
    if (fd < 0) return nullptr;
    int descSize = 0;
    if (ioctl(fd, HIDIOCGRDESCSIZE, &descSize) < 0 || descSize <= 0 || descSize > HID_MAX_DESCRIPTOR_SIZE) {
        return nullptr;
    }
    struct hidraw_report_descriptor rptDesc{};
    rptDesc.size = static_cast<uint32_t>(descSize);
    if (ioctl(fd, HIDIOCGRDESC, &rptDesc) < 0) {
        return nullptr;
    }
    jbyteArray out = env->NewByteArray(descSize);
    if (out != nullptr) {
        env->SetByteArrayRegion(out, 0, descSize, reinterpret_cast<const jbyte*>(rptDesc.value));
    }
    return out;
}

JNIEXPORT jintArray JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeGetRawInfo(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd
) {
    if (fd < 0) return nullptr;
    struct hidraw_devinfo info{};
    if (ioctl(fd, HIDIOCGRAWINFO, &info) < 0) {
        return nullptr;
    }
    jint vals[3] = {
        static_cast<jint>(info.bustype),
        static_cast<jint>(static_cast<uint16_t>(info.vendor)),
        static_cast<jint>(static_cast<uint16_t>(info.product))
    };
    jintArray out = env->NewIntArray(3);
    if (out != nullptr) {
        env->SetIntArrayRegion(out, 0, 3, vals);
    }
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_aula_hub_hidraw_NativeHidraw_nativeStrError(
    JNIEnv* env,
    jobject /* thiz */,
    jint err
) {
    int positiveErr = (err < 0) ? -err : err;
    return env->NewStringUTF(strerror(positiveErr));
}

} // extern "C"
