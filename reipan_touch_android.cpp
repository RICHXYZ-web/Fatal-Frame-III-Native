#include "reipan_touch.h"

#ifdef __ANDROID__

#include <jni.h>
#include <sched.h>
#include <unistd.h>

#include <SDL3/SDL_events.h>
#include <SDL3/SDL_keyboard.h>
#include <SDL3/SDL_timer.h>
#include <SDL3/SDL_video.h>

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <mutex>

extern "C" int ReiPan_InputMenuHeld(void);

namespace
{
/* The RmlUi menus (options, pause, game files) read SDL key events, not the
 * pad state the game reads.  While a menu holds the controls the pad's
 * D-pad, CROSS and CIRCLE are therefore also sent as arrow, Return and Escape
 * keys.  Outside a menu nothing is sent, so CIRCLE does not open the pause
 * menu in the middle of play. */
struct KeyMap
{
    int button;
    SDL_Scancode scancode;
};
const KeyMap kKeyMap[] = {
    {0, SDL_SCANCODE_UP},      {1, SDL_SCANCODE_DOWN},
    {2, SDL_SCANCODE_LEFT},    {3, SDL_SCANCODE_RIGHT},
    {5, SDL_SCANCODE_RETURN},  {7, SDL_SCANCODE_ESCAPE},
};
int g_key_down = 0; /* bit per kKeyMap entry whose DOWN was sent without its UP */

void PushKey(SDL_Scancode scancode, bool down)
{
    SDL_Event e;
    SDL_zero(e);
    e.type = down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP;
    e.key.timestamp = SDL_GetTicksNS();
    SDL_Window *w = SDL_GetKeyboardFocus();
    e.key.windowID = w != nullptr ? SDL_GetWindowID(w) : 0;
    e.key.scancode = scancode;
    e.key.key = SDL_GetKeyFromScancode(scancode, SDL_KMOD_NONE, false);
    e.key.mod = SDL_KMOD_NONE;
    e.key.down = down;
    e.key.repeat = false;
    SDL_PushEvent(&e);
}

void BridgeMenuKeys(int before, int now)
{
    const int menu = ReiPan_InputMenuHeld();
    for (int i = 0; i < (int)(sizeof(kKeyMap) / sizeof(kKeyMap[0])); i++)
    {
        const int bit = 1 << kKeyMap[i].button;
        const bool was = (before & bit) != 0;
        const bool is = (now & bit) != 0;
        if (is && !was && menu != 0)
        {
            PushKey(kKeyMap[i].scancode, true);
            g_key_down |= 1 << i;
        }
        else if (!is && (g_key_down & (1 << i)) != 0)
        {
            PushKey(kKeyMap[i].scancode, false);
            g_key_down &= ~(1 << i);
        }
    }
}

std::atomic<int> g_buttons{0};
std::atomic<int> g_axis[4] = {{0}, {0}, {0}, {0}};
std::atomic<int> g_paused{0};
/* Held for the whole of a frame that touches the swapchain. */
std::mutex g_render_mutex;
}

extern "C" {

JNIEXPORT void JNICALL
Java_org_reipan_fatalframe3_ReiPanActivity_nativeTouchPad(
    JNIEnv *, jclass, jint buttons, jint lx, jint ly, jint rx, jint ry)
{
    const int before = g_buttons.exchange(buttons, std::memory_order_relaxed);
    BridgeMenuKeys(before, buttons);
    g_axis[0].store(lx, std::memory_order_relaxed);
    g_axis[1].store(ly, std::memory_order_relaxed);
    g_axis[2].store(rx, std::memory_order_relaxed);
    g_axis[3].store(ry, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_org_reipan_fatalframe3_ReiPanActivity_nativeSetPaused(
    JNIEnv *, jclass, jboolean paused)
{
    g_paused.store(paused ? 1 : 0, std::memory_order_seq_cst);
    if (paused)
    {
        /* Wait out a frame already in flight: onPause comes before the
         * surface is destroyed, so once this returns no frame is touching the
         * swapchain and every later one sees the flag and stays away. */
        g_render_mutex.lock();
        g_render_mutex.unlock();
    }
}

int ReiPan_AndroidRenderEnter(void)
{
    g_render_mutex.lock();
    if (g_paused.load(std::memory_order_seq_cst) != 0)
    {
        g_render_mutex.unlock();
        return 0;
    }
    return 1;
}

void ReiPan_AndroidRenderLeave(void)
{
    g_render_mutex.unlock();
}

int ReiPan_AndroidPaused(void)
{
    return g_paused.load(std::memory_order_relaxed);
}

/* Pin the calling thread to the CPU's fastest cores (the two Cortex-A76 of a
 * Helio G99, say).  The game thread is one hot thread; left to the scheduler it
 * can sit on a little core for a while.  Does nothing when the CPU reports one
 * speed for every core or sysfs cannot be read. */
void ReiPan_AndroidBoostThread(void)
{
    long freq[16];
    long best = 0;
    int n = 0;
    for (; n < 16; n++)
    {
        char path[96];
        std::snprintf(path, sizeof(path),
                      "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", n);
        std::FILE *f = std::fopen(path, "r");
        if (f == nullptr)
        {
            break;
        }
        freq[n] = 0;
        if (std::fscanf(f, "%ld", &freq[n]) != 1)
        {
            freq[n] = 0;
        }
        std::fclose(f);
        if (freq[n] > best)
        {
            best = freq[n];
        }
    }
    if (n < 2 || best <= 0)
    {
        return;
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    int fast = 0;
    for (int i = 0; i < n; i++)
    {
        if (freq[i] == best)
        {
            CPU_SET(i, &set);
            fast++;
        }
    }
    if (fast == 0 || fast == n)
    {
        return;
    }
    sched_setaffinity(0, sizeof(set), &set);
}

int ReiPan_TouchButtonHeld(int index)
{
    if (index < 0 || index >= 16)
    {
        return 0;
    }
    return (g_buttons.load(std::memory_order_relaxed) >> index) & 1;
}

unsigned char ReiPan_TouchStickValue(int index)
{
    if (index < 0 || index >= 4)
    {
        return 127;
    }
    int axis = g_axis[index].load(std::memory_order_relaxed);
    if (axis < -32768)
    {
        axis = -32768;
    }
    else if (axis > 32767)
    {
        axis = 32767;
    }
    /* The same mapping reipan_input.cpp uses for a gamepad axis. */
    return (unsigned char)((axis + 32768) * 255 / 65535);
}

} /* extern "C" */

#else /* not Android: no touch pad */

extern "C" {
int ReiPan_AndroidPaused(void) { return 0; }
int ReiPan_AndroidRenderEnter(void) { return 1; }
void ReiPan_AndroidRenderLeave(void) {}
void ReiPan_AndroidBoostThread(void) {}
int ReiPan_TouchButtonHeld(int) { return 0; }
unsigned char ReiPan_TouchStickValue(int) { return 127; }
}

#endif
