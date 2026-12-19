/* I2C 总线上的一次读或写（鉴权芯片用）。寄存器怎么读写在 Kotlin 那边。 */
#include <fcntl.h>
#include <jni.h>
#include <linux/i2c-dev.h>
#include <linux/i2c.h>
#include <stdint.h>
#include <sys/ioctl.h>
#include <unistd.h>

JNIEXPORT jint JNICALL Java_com_camry_play_carplay_I2c_open0(JNIEnv *env, jclass c, jstring jpath) {
    (void)c;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!path) return -1;
    int fd = open(path, O_RDWR | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return fd;
}

JNIEXPORT void JNICALL Java_com_camry_play_carplay_I2c_close0(JNIEnv *env, jclass c, jint fd) {
    (void)env, (void)c;
    close(fd);
}

JNIEXPORT jboolean JNICALL Java_com_camry_play_carplay_I2c_transfer(JNIEnv *env, jclass c, jint fd, jint address,
                                                                    jbyteArray data, jint len, jboolean read) {
    (void)c;
    uint8_t buf[256];
    if (len < 1 || len > (jint)sizeof buf || len > (*env)->GetArrayLength(env, data)) return JNI_FALSE;
    if (!read) (*env)->GetByteArrayRegion(env, data, 0, len, (jbyte *)buf);
    struct i2c_msg msg = {.addr = (uint16_t)address, .flags = read ? I2C_M_RD : 0, .len = (uint16_t)len, .buf = buf};
    struct i2c_rdwr_ioctl_data io = {.msgs = &msg, .nmsgs = 1};
    if (ioctl(fd, I2C_RDWR, &io) != 1) return JNI_FALSE;
    if (read) (*env)->SetByteArrayRegion(env, data, 0, len, (jbyte *)buf);
    return JNI_TRUE;
}
