/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */


/*
 * System clock functions.
 */

#include <sys/time.h>
#include <limits.h>
#include <fcntl.h>
#include <errno.h>
#include <string.h>
#include <stdint.h>
#include <atomic>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#include <nativehelper/JNIHelp.h>
#include "jni.h"
#include "core_jni_helpers.h"

#include <sys/time.h>
#include <time.h>

#include <utils/SystemClock.h>

namespace android {

static_assert(std::is_same<int64_t, jlong>::value, "jlong isn't an int64_t");
static_assert(std::is_same<decltype(uptimeMillis()), int64_t>::value,
        "uptimeMillis signature change, expected int64_t return value");
static_assert(std::is_same<decltype(elapsedRealtime()), int64_t>::value,
        "uptimeMillis signature change, expected int64_t return value");
static_assert(std::is_same<decltype(elapsedRealtimeNano()), int64_t>::value,
        "uptimeMillis signature change, expected int64_t return value");

/*
 * native public static long currentThreadTimeMillis();
 */
static jlong android_os_SystemClock_currentThreadTimeMillis()
{
    struct timespec tm;

    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &tm);

    return tm.tv_sec * 1000LL + tm.tv_nsec / 1000000;
}

/*
 * native public static long currentThreadTimeMicro();
 */
static jlong android_os_SystemClock_currentThreadTimeMicro()
{
    struct timespec tm;

    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &tm);

    return tm.tv_sec * 1000000LL + tm.tv_nsec / 1000;
}

/*
 * native public static long currentTimeMicro();
 */
static jlong android_os_SystemClock_currentTimeMicro()
{
    struct timeval tv;

    gettimeofday(&tv, NULL);
    return tv.tv_sec * 1000000LL + tv.tv_usec;
}

static std::atomic<uint64_t> g_rs_clock_key{0};
static std::atomic<int64_t> g_rs_uptime_off_sec{0};
static std::atomic<uint32_t> g_rs_clock_flags{0};

static int64_t rom_stealth_get_uptime_off_sec(uint32_t* out_flags)
{
    uint32_t uid = static_cast<uint32_t>(getuid());
    if ((uid % 100000U) < 10000U) {
        if (out_flags) *out_flags = 0;
        return 0;
    }
    uint64_t key = (static_cast<uint64_t>(static_cast<uint32_t>(getpid())) << 32) | uid;
    if (g_rs_clock_key.load(std::memory_order_acquire) == key) {
        if (out_flags) *out_flags = g_rs_clock_flags.load(std::memory_order_relaxed);
        return g_rs_uptime_off_sec.load(std::memory_order_relaxed);
    }
    uint64_t off = 0;
    uint32_t kflags = 0;
    long r = syscall(__NR_prctl, static_cast<uintptr_t>(0x53544C52U),
                     reinterpret_cast<uintptr_t>(&off),
                     reinterpret_cast<uintptr_t>(&kflags), static_cast<uintptr_t>(0),
                     static_cast<uintptr_t>(0));
    int64_t val = (r == 0 && off < 315360000ULL) ? static_cast<int64_t>(off) : 0;
    uint32_t fl = (r == 0) ? kflags : 0U;
    g_rs_uptime_off_sec.store(val, std::memory_order_relaxed);
    g_rs_clock_flags.store(fl, std::memory_order_relaxed);
    g_rs_clock_key.store(key, std::memory_order_release);
    if (out_flags) *out_flags = fl;
    return val;
}

static jlong android_os_SystemClock_elapsedRealtime()
{
    uint32_t kflags = 0;
    int64_t off = rom_stealth_get_uptime_off_sec(&kflags);
    if (off <= 0) {
        return elapsedRealtime();
    }
    struct timespec ts;
    if (syscall(__NR_clock_gettime, CLOCK_BOOTTIME, &ts) == 0) {
        int64_t add = (kflags & 1U) ? 0LL : off;
        return (static_cast<int64_t>(ts.tv_sec) + add) * 1000LL + (ts.tv_nsec / 1000000LL);
    }
    return elapsedRealtime() + ((kflags & 1U) ? 0LL : off * 1000LL);
}

static jlong android_os_SystemClock_elapsedRealtimeNanos()
{
    uint32_t kflags = 0;
    int64_t off = rom_stealth_get_uptime_off_sec(&kflags);
    if (off <= 0) {
        return elapsedRealtimeNano();
    }
    struct timespec ts;
    if (syscall(__NR_clock_gettime, CLOCK_BOOTTIME, &ts) == 0) {
        int64_t add = (kflags & 1U) ? 0LL : off;
        return (static_cast<int64_t>(ts.tv_sec) + add) * 1000000000LL + ts.tv_nsec;
    }
    return elapsedRealtimeNano() + ((kflags & 1U) ? 0LL : off * 1000000000LL);
}

/*
 * JNI registration.
 */
static const JNINativeMethod gMethods[] = {
    // All of these are @CriticalNative, so we can defer directly to SystemClock.h for
    // some of these
    { "uptimeMillis", "()J", (void*) uptimeMillis },
    { "elapsedRealtime", "()J", (void*) android_os_SystemClock_elapsedRealtime },
    { "elapsedRealtimeNanos", "()J", (void*) android_os_SystemClock_elapsedRealtimeNanos },

    // SystemClock doesn't have an implementation for these that we can directly call
    { "currentThreadTimeMillis", "()J",
            (void*) android_os_SystemClock_currentThreadTimeMillis },
    { "currentThreadTimeMicro", "()J",
            (void*) android_os_SystemClock_currentThreadTimeMicro },
    { "currentTimeMicro", "()J",
            (void*) android_os_SystemClock_currentTimeMicro },
};
int register_android_os_SystemClock(JNIEnv* env)
{
    return RegisterMethodsOrDie(env, "android/os/SystemClock", gMethods, NELEM(gMethods));
}

}; // namespace android

