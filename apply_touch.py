#!/usr/bin/env python3
"""Adds the on-screen DualShock to the Android build.

Run from the repo root, after android-port/apply.py:
    python3 touch/apply_touch.py
"""
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def put(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copyfile(os.path.join(HERE, src), dst)
    print("copied:", dst)


def patch(path, old, new):
    s = open(path, encoding="utf-8").read()
    if new in s:
        print("already patched:", path)
        return
    if s.count(old) != 1:
        sys.exit("ERROR: expected 1 match in %s, found %d for:\n%s" % (path, s.count(old), old))
    open(path, "w", encoding="utf-8").write(s.replace(old, new))
    print("patched:", path)


put("reipan_touch.h", "src/reipan/io/reipan_touch.h")
put("reipan_touch_android.cpp", "src/reipan/io/reipan_touch_android.cpp")
put("ReiPanActivity.java",
    "android/app/src/main/java/org/reipan/fatalframe3/ReiPanActivity.java")

I = "src/reipan/io/reipan_input.cpp"

# the header
patch(I,
      '#include "reipan_paths.h"\n',
      '#include "reipan_paths.h"\n#include "reipan_touch.h"\n')

# no keyboard on the touch build: its bindings (WASD, arrows, ...) read nothing
patch(I,
      "    case REIPAN_SRC_KEY:\n"
      "        return KeyDown(keys, src->code) ? REIPAN_SRC_FULL : 0;\n",
      "    case REIPAN_SRC_KEY:\n"
      "#ifdef __ANDROID__\n"
      "        return 0;\n"
      "#else\n"
      "        return KeyDown(keys, src->code) ? REIPAN_SRC_FULL : 0;\n"
      "#endif\n")

# the touch pad's buttons count as a held button
patch(I,
      "static int ButtonHeldRaw(int index, const bool *keys)\n{\n    int i;\n\n",
      "static int ButtonHeldRaw(int index, const bool *keys)\n{\n    int i;\n\n"
      "    if (ReiPan_TouchButtonHeld(index) != 0)\n    {\n        return 1;\n    }\n\n")

# ...at full pressure
patch(I,
      "    if (ReiPan_MenuMouseHeld(index) != 0)\n        return 255;\n    EnsureBindings();\n",
      "    if (ReiPan_MenuMouseHeld(index) != 0)\n        return 255;\n"
      "    if (ReiPan_TouchButtonHeld(index) != 0)\n        return 255;\n    EnsureBindings();\n")

# the touch sticks join the gamepad and key sticks: the biggest push wins
patch(I,
      "    return (unsigned char)((AbsInt(analog_value - 127) >= AbsInt(digital_value - 127))\n"
      "                               ? analog_value\n"
      "                               : digital_value);\n}\n",
      "    int best = (AbsInt(analog_value - 127) >= AbsInt(digital_value - 127))\n"
      "                   ? analog_value\n"
      "                   : digital_value;\n"
      "    const int touch_value = ReiPan_TouchStickValue(index);\n"
      "    if (AbsInt(touch_value - 127) > AbsInt(best - 127))\n    {\n        best = touch_value;\n    }\n"
      "    return (unsigned char)best;\n}\n")

# the RmlUi menus read SDL key events: tell the touch pad when one holds the controls
patch(I,
      "void ReiPan_InputSetMenuSuppressed(int suppressed)\n{\n"
      "    s_menu_suppressed = suppressed != 0 ? 1 : 0;\n    ApplySuppression();\n}\n",
      "void ReiPan_InputSetMenuSuppressed(int suppressed)\n{\n"
      "    s_menu_suppressed = suppressed != 0 ? 1 : 0;\n    ApplySuppression();\n}\n\n"
      "int ReiPan_InputMenuHeld(void)\n{\n    return s_menu_suppressed;\n}\n")

# ---- no PC overlay on the touch build ---------------------------------------
# The ImGui menu bar (Settings / Assists / Debug) holds the keyboard, mouse and
# PC window settings.  There is no keyboard or mouse here, so the bar never
# draws and reads as hidden.
U = "src/reipan/reipan_ui/reipan_ui.cpp"
patch(U,
      "void DrawMainMenuBar()\n{\n    if (!g_show_main_menu_bar)\n",
      "void DrawMainMenuBar()\n{\n"
      "#ifdef __ANDROID__\n    return;\n#endif\n"
      "    if (!g_show_main_menu_bar)\n")
patch(U,
      "bool MainMenuBarVisible()\n{\n    return g_show_main_menu_bar;\n}\n",
      "bool MainMenuBarVisible()\n{\n"
      "#ifdef __ANDROID__\n    return false;\n#else\n    return g_show_main_menu_bar;\n#endif\n}\n")

# Mouse look never captures the pointer on the touch build.
G = "src/reipan/io/reipan_game_mouse.cpp"
patch(G,
      "    SetCapture(g_look_requested && g_set.look && g_available &&\n"
      "               !ReiPanUi::MainMenuBarVisible());\n",
      "#ifdef __ANDROID__\n    SetCapture(0);\n#else\n"
      "    SetCapture(g_look_requested && g_set.look && g_available &&\n"
      "               !ReiPanUi::MainMenuBarVisible());\n#endif\n")

# ---- a phone panel is ~4x the PS2's pixels: rasterise at PS2 density x 1.5 ----
# The default (match_window) renders at the screen's 1612x720; on a Helio G99's
# Mali-G57 the fill cost is what drags the frame rate down.  native x 1.5 is
# 960x672, upscaled.  Only the untouched default is moved, so a reipan.ini that
# asks for native or window_scale keeps its own mode and scale.
C = "src/reipan/reipan_config.cpp"
patch(C,
      '    ReadFloat("render", "scale", &r->render_scale);\n',
      '    ReadFloat("render", "scale", &r->render_scale);\n'
      '#ifdef __ANDROID__\n'
      '    if (r->render_mode == REIPAN_RENDER_RES_MATCH_WINDOW)\n    {\n'
      '        r->render_mode = REIPAN_RENDER_RES_NATIVE_PS2;\n'
      '        r->render_scale = 1.5f;\n    }\n'
      '#endif\n')

# ---- renderer: no frames while the app is in the background; fast cores ------
# Backgrounding the app destroys the surface; acquiring a swapchain texture
# for it afterwards crashes inside SDL (SIGSEGV in SDL_AcquireGPUSwapchainTexture).
# The game thread is one hot thread: keep it on the fast cores (Cortex-A76).
R = "src/reipan/rendering/reipan_renderer.cpp"
patch(R,
      '#include "../io/reipan_paths.h"\n',
      '#include "../io/reipan_paths.h"\n#include "../io/reipan_touch.h"\n')
patch(R,
      "bool PresentFrame(bool repeat, float geometry_t = -1.0f, bool visibility = false)\n{\n"
      "    const uint64_t acquire_start =",
      "bool PresentFrame(bool repeat, float geometry_t = -1.0f, bool visibility = false)\n{\n"
      "#ifdef __ANDROID__\n"
      "    struct ReiPanRenderScope\n    {\n"
      "        bool ok;\n"
      "        ReiPanRenderScope() : ok(ReiPan_AndroidRenderEnter() != 0) {}\n"
      "        ~ReiPanRenderScope()\n        {\n            if (ok)\n            {\n                ReiPan_AndroidRenderLeave();\n            }\n        }\n"
      "    } reipan_render_scope;\n"
      "    if (!reipan_render_scope.ok)\n    {\n        SDL_Delay(20);\n        return false;\n    }\n"
      "#endif\n"
      "    const uint64_t acquire_start =")
patch(R,
      "void ReiPan_RendererEndFrame(void)\n{\n    bool presented;\n    bool present_due;\n\n",
      "void ReiPan_RendererEndFrame(void)\n{\n    bool presented;\n    bool present_due;\n\n"
      "#ifdef __ANDROID__\n"
      "    {\n        static thread_local bool boosted = false;\n"
      "        if (!boosted)\n        {\n            boosted = true;\n            ReiPan_AndroidBoostThread();\n        }\n    }\n"
      "#endif\n")


# ---- /storage/emulated/0/FatalFrame3: log, settings, saves and the disc ----------
# The folder is the player's own: the log (reipan.log), reipan.ini and the memory
# card live there, and a disc image dropped in it is found before anything else.
# Needs "All files access"; without it the app falls back to its private folder.
P = "src/reipan/io/reipan_paths.cpp"

patch(P, "#include <filesystem>\n",
      "#include <algorithm>\n#include <cctype>\n#include <filesystem>\n")

helpers_user = r"""#ifdef __ANDROID__
// REIPAN_FF3_FOLDER_BEGIN
const char *const kAppFolder = "/storage/emulated/0/FatalFrame3/";

/* The folder, created if need be, or an empty string when this app cannot write
 * there (no "All files access" yet).  Written to once to be sure. */
std::string WritableAppFolder()
{
    std::error_code ec;
    std::filesystem::create_directories(kAppFolder, ec);

    const std::string probe = std::string(kAppFolder) + ".write_test";
    SDL_IOStream *io = SDL_IOFromFile(probe.c_str(), "wb");
    if (io == nullptr)
    {
        return std::string();
    }
    SDL_CloseIO(io);
    std::filesystem::remove(probe, ec);
    return kAppFolder;
}

/* The settings and the card the app kept privately before, carried over the
 * one time the shared folder has none of its own. */
void CarryOverInternalData(const std::string &from_dir, const std::string &to_dir)
{
    struct Item
    {
        const char *name;
        bool        directory;
    };
    static const Item items[] = {
        {"reipan.ini", false},
        {"memcard", true},
    };

    for (const Item &item : items)
    {
        const std::filesystem::path from = std::filesystem::path(from_dir) / item.name;
        const std::filesystem::path to   = std::filesystem::path(to_dir) / item.name;
        std::error_code ec;

        if (std::filesystem::exists(to, ec) || !std::filesystem::exists(from, ec))
        {
            continue;
        }
        if (item.directory)
        {
            std::filesystem::copy(from, to, std::filesystem::copy_options::recursive, ec);
        }
        else
        {
            std::filesystem::copy_file(from, to, ec);
        }
    }
}
// REIPAN_FF3_FOLDER_END
#endif

"""
patch(P, "std::string ComputeUserDir()\n{\n", helpers_user + "std::string ComputeUserDir()\n{\n")

patch(P,
      "    std::error_code ec;\n    std::filesystem::create_directories(dir, ec);\n\n    MigrateLegacyUserData(dir);\n",
      "#ifdef __ANDROID__\n"
      "    if (!overridden)\n    {\n"
      "        const std::string shared = WritableAppFolder();\n"
      "        if (!shared.empty())\n        {\n"
      "            CarryOverInternalData(dir, shared);\n"
      "            dir = shared;\n"
      "        }\n"
      "        else\n        {\n"
      "            SDL_Log(\"ReiPan paths: %s is not writable yet (All files access?); \"\n"
      "                    \"keeping the log and settings in %s\", kAppFolder, dir.c_str());\n"
      "        }\n"
      "    }\n"
      "#endif\n\n"
      "    std::error_code ec;\n    std::filesystem::create_directories(dir, ec);\n\n    MigrateLegacyUserData(dir);\n")

finder = r"""#ifdef __ANDROID__
// REIPAN_FF3_ISO_BEGIN
/* A disc image sitting in the FatalFrame3 folder: the player's own place for
 * it, tried before anything found elsewhere. */
std::string FindAppFolderIso()
{
    std::vector<std::string> names;
    std::error_code          ec;

    for (const auto &entry : std::filesystem::directory_iterator(kAppFolder, ec))
    {
        std::error_code e2;
        if (!entry.is_regular_file(e2))
        {
            continue;
        }
        std::string ext = entry.path().extension().string();
        for (char &c : ext)
        {
            c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        }
        if (ext == ".iso" || ext == ".bin" || ext == ".img")
        {
            names.push_back(ForwardSlashes(entry.path().string()));
        }
    }
    std::sort(names.begin(), names.end());

    for (const std::string &name : names)
    {
        if (FindGameInImage(name, nullptr) == REIPAN_GAMEFILE_OK)
        {
            SDL_Log("ReiPan paths: found a disc image in %s: %s", kAppFolder, name.c_str());
            return name;
        }
    }
    return std::string();
}
// REIPAN_FF3_ISO_END
"""
patch(P,
      "#ifdef __ANDROID__\n/* A disc image kept anywhere on shared storage (Download, Documents, an SD\n",
      finder + "\n/* A disc image kept anywhere on shared storage (Download, Documents, an SD\n")

patch(P,
      "    scanned_at = now;\n    cached.clear();\n",
      "    scanned_at = now;\n    cached.clear();\n\n"
      "    cached = FindAppFolderIso();\n    if (!cached.empty())\n    {\n        return cached;\n    }\n")

patch(P,
      "    std::string sideloaded;\n    if (configured[0] == '\\0' || !HoldsGameFiles(configured))\n    {\n",
      "    std::string sideloaded = FindAppFolderIso();\n"
      "    if (!sideloaded.empty())\n    {\n        configured = sideloaded.c_str();\n    }\n"
      "    else if (configured[0] == '\\0' || !HoldsGameFiles(configured))\n    {\n")
