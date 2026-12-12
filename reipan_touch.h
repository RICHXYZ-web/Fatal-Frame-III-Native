#ifndef REIPAN_TOUCH_H
#define REIPAN_TOUCH_H

/*
 * On-screen DualShock for the Android build.  The Java overlay
 * (ReiPanActivity) tracks the fingers and hands the finished pad state down
 * through JNI; reipan_input.cpp reads it back here beside the keyboard and
 * gamepad sources.  Off Android every call answers "nothing pressed".
 *
 * Button indices are the logical PS2 pad order used by reipan_input.cpp:
 *  0 UP 1 DOWN 2 LEFT 3 RIGHT 4 TRIANGLE 5 CROSS 6 SQUARE 7 CIRCLE
 *  8 L1 9 L2 10 R1 11 R2 12 START 13 SELECT 14 L3 15 R3
 * Stick indices: 0 left X, 1 left Y, 2 right X, 3 right Y.
 */

#ifdef __cplusplus
extern "C" {
#endif

int ReiPan_TouchButtonHeld(int index);

/* Android: 1 while the activity is paused (surface gone), else 0. */
int ReiPan_AndroidPaused(void);

/* Android: bracket a frame that touches the swapchain.  Enter returns 0 (and
 * holds nothing) while the app is in the background; when it returns 1 the
 * caller must call Leave.  Going to the background waits for a frame that is
 * already in flight, so the surface is never destroyed under one. */
int ReiPan_AndroidRenderEnter(void);
void ReiPan_AndroidRenderLeave(void);

/* Android: pin the calling thread to the fastest CPU cores. */
void ReiPan_AndroidBoostThread(void);

/* 0..255 with 127 at rest, the byte the PS2 pad protocol carries. */
unsigned char ReiPan_TouchStickValue(int index);

#ifdef __cplusplus
}
#endif

#endif
