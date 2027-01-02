#include "geometry.h"
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <jni.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <optional>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace {
constexpr char kLogTag[] = "TouchVR";
constexpr float kPanelDistance = 2.5f;
constexpr float kPanelWidth = 3.2f;
constexpr float kPanelAspect = 16.0f / 9.0f;
constexpr float kOverlayViewFraction = 0.9f;
constexpr float kMinScale = 0.65f;
constexpr float kMaxScale = 1.45f;
constexpr int32_t kWidth = 1920;
constexpr int32_t kHeight = 1080;
constexpr int32_t kCursorPixels = 32;
constexpr XrPosef kIdentity{{0, 0, 0, 1}, {0, 0, 0}};
constexpr auto kViewConfiguration = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
constexpr auto kPoseValid =
    XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
constexpr auto kPoseTracked =
    kPoseValid | XR_SPACE_LOCATION_POSITION_TRACKED_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;

constexpr float kPi = 3.14159265358979323846f;
enum class Orientation { Normal = 0, FlipY = 1, Rotate180 = 2 };
enum class Projection { Flat = 0, Curved = 1, HalfSphere = 2, Sphere = 3, Fill = 4, Fit = 5 };

struct Settings {
    Projection projection = Projection::Flat;
    Orientation orientation = Orientation::Normal;
    bool surfaceFlip = false;
    int stereo = 0;
    bool full = false;
    bool swap = false;
    touchvr::ImageSize decodedSize{kWidth, kHeight};
    float aspect = kPanelAspect;
    float scale = 1.0f;
    bool recenter = true;
    bool videoVisible = false;
    bool browsing = false;
};

struct Commands {
    std::mutex mutex;
    Settings settings;
    std::atomic<bool> stop{false};
    std::atomic<bool> started{false};
};

std::mutex requestsMutex;
std::mutex runtimeMutex;
struct Request {
    jweak owner;
    std::shared_ptr<Commands> commands;
};
std::vector<Request> requests;

std::shared_ptr<Commands> requestFor(JNIEnv* env, jobject owner) {
    std::scoped_lock lock(requestsMutex);
    for (auto entry = requests.begin(); entry != requests.end();) {
        if (env->IsSameObject(entry->owner, nullptr)) {
            env->DeleteWeakGlobalRef(entry->owner);
            entry = requests.erase(entry);
        } else if (env->IsSameObject(entry->owner, owner)) {
            return entry->commands;
        } else {
            ++entry;
        }
    }

    auto commands = std::make_shared<Commands>();
    jweak ref = env->NewWeakGlobalRef(owner);
    if (ref == nullptr) return nullptr; // The VM already has an allocation exception pending.
    requests.push_back({ref, commands});
    return commands;
}

XrVector3f operator+(XrVector3f a, XrVector3f b) {
    return {a.x + b.x, a.y + b.y, a.z + b.z};
}

XrVector3f operator-(XrVector3f a, XrVector3f b) {
    return {a.x - b.x, a.y - b.y, a.z - b.z};
}

XrVector3f operator*(XrVector3f v, float amount) {
    return {v.x * amount, v.y * amount, v.z * amount};
}

XrVector3f cross(XrVector3f a, XrVector3f b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}

float dot(XrVector3f a, XrVector3f b) {
    return a.x * b.x + a.y * b.y + a.z * b.z;
}

XrVector3f normalize(XrVector3f v) {
    return v * (1.0f / std::sqrt(dot(v, v)));
}

XrQuaternionf inverse(XrQuaternionf q) {
    return {-q.x, -q.y, -q.z, q.w};
}

XrQuaternionf operator*(XrQuaternionf a, XrQuaternionf b) {
    const XrVector3f av{a.x, a.y, a.z};
    const XrVector3f bv{b.x, b.y, b.z};
    const auto xyz = cross(av, bv) + bv * a.w + av * b.w;
    return {xyz.x, xyz.y, xyz.z, a.w * b.w - dot(av, bv)};
}

XrVector3f rotate(XrQuaternionf q, XrVector3f v) {
    const XrVector3f xyz{q.x, q.y, q.z};
    const auto twiceCross = cross(xyz, v) * 2.0f;
    return v + twiceCross * q.w + cross(xyz, twiceCross);
}

XrPosef compose(XrPosef base, XrPosef child) {
    return {base.orientation * child.orientation,
            base.position + rotate(base.orientation, child.position)};
}

XrPosef inverse(XrPosef pose) {
    const auto q = inverse(pose.orientation);
    return {q, rotate(q, pose.position * -1.0f)};
}

// Yaw about world up, followed by pitch about the screen's horizontal axis.
XrQuaternionf screenOrientation(XrVector3f forward, XrVector3f right) {
    const float yaw = std::atan2(-right.z, right.x);
    const float pitch = std::atan2(forward.y, -dot(cross(right, {0, 1, 0}), forward));
    const XrQuaternionf yawRotation{0, std::sin(yaw / 2), 0, std::cos(yaw / 2)};
    const XrQuaternionf pitchRotation{std::sin(pitch / 2), 0, 0, std::cos(pitch / 2)};
    return yawRotation * pitchRotation;
}

struct Hit {
    float x;
    float y;

    bool inside() const {
        return x >= 0 && x <= 1 && y >= 0 && y <= 1;
    }

    Hit clamped() const {
        return {std::clamp(x, 0.0f, 1.0f), std::clamp(y, 0.0f, 1.0f)};
    }
};

std::optional<Hit> intersect(XrPosef ray, XrPosef panel, XrExtent2Df size, bool curved) {
    const auto localRay = compose(inverse(panel), ray);
    const auto direction = rotate(localRay.orientation, {0, 0, -1});
    if (curved) {
        const auto p = localRay.position;
        Hit hit{};
        if (!touchvr::intersectCurve(p.x, p.y, p.z, direction.x, direction.y, direction.z,
                                     size.width, size.height, kPanelDistance, hit.x, hit.y)) return {};
        return hit;
    }
    if (direction.z >= -0.0001f || localRay.position.z <= 0) return {};
    const auto point = localRay.position + direction * (-localRay.position.z / direction.z);
    return Hit{0.5f + point.x / size.width, 0.5f - point.y / size.height};
}

bool inside(const std::optional<Hit>& hit) {
    return hit && hit->inside();
}

bool pressed(float value, bool previous) {
    return value > (previous ? 0.45f : 0.65f);
}

void check(XrResult result, const char* operation) {
    if (XR_FAILED(result) || result == XR_SESSION_LOSS_PENDING) {
        throw std::runtime_error(std::string(operation) + " (OpenXR " + std::to_string(result) + ")");
    }
}

void eglCheck(bool success, const char* operation) {
    if (!success) {
        throw std::runtime_error(std::string(operation) + " (EGL " +
                                 std::to_string(eglGetError()) + ")");
    }
}

template<typename Function>
Function load(XrInstance instance, const char* name) {
    PFN_xrVoidFunction function = nullptr;
    check(xrGetInstanceProcAddr(instance, name, &function), name);
    if (!function) throw std::runtime_error(std::string("OpenXR missing ") + name);
    return reinterpret_cast<Function>(function);
}

class JavaCallbacks {
public:
    JavaCallbacks(JNIEnv* env, jobject owner) : env(env), owner(owner) {
        const auto cls = env->GetObjectClass(owner);
        if (!cls) return;
        failureMethod = env->GetMethodID(cls, "failure", "(Ljava/lang/String;)V");
        if (!env->ExceptionCheck()) {
            surfacesMethod = env->GetMethodID(cls, "surfaces", "(Landroid/view/Surface;Landroid/view/Surface;)V");
        }
        if (!env->ExceptionCheck()) pointerMethod = env->GetMethodID(cls, "pointer", "(IFF)V");
        if (!env->ExceptionCheck()) backMethod = env->GetMethodID(cls, "back", "()V");
        if (!env->ExceptionCheck()) scaleMethod = env->GetMethodID(cls, "scaleChanged", "(F)V");
        if (!env->ExceptionCheck()) capabilitiesMethod = env->GetMethodID(cls, "capabilities", "(ZZZZZ)V");
        env->DeleteLocalRef(cls);
    }

    bool valid() const {
        return failureMethod && surfacesMethod && pointerMethod && backMethod && scaleMethod && capabilitiesMethod;
    }

    bool surfaces(jobject video, jobject ui) const {
        env->CallVoidMethod(owner, surfacesMethod, video, ui);
        return completed("surfaces");
    }

    void pointer(jint action, Hit hit) const {
        env->CallVoidMethod(owner, pointerMethod, action, hit.x, hit.y);
        completed("pointer");
    }

    void back() const {
        env->CallVoidMethod(owner, backMethod);
        completed("back");
    }

    void capabilities(bool stereo, bool panorama, bool curve, bool flip, bool defaultFlip) const {
        env->CallVoidMethod(owner, capabilitiesMethod, stereo, panorama, curve, flip, defaultFlip);
        completed("capabilities");
    }

    void scaleChanged(float scale) const {
        env->CallVoidMethod(owner, scaleMethod, scale);
        completed("scaleChanged");
    }

    void failure(const char* reason) const {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", reason);
        if (!failureMethod || env->ExceptionCheck()) return;
        const auto message = env->NewStringUTF(reason);
        if (!message) return;
        env->CallVoidMethod(owner, failureMethod, message);
        env->DeleteLocalRef(message);
        completed("failure");
    }

private:
    bool completed(const char* callback) const {
        if (!env->ExceptionCheck()) return true;
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Exception in Java %s callback", callback);
        env->ExceptionClear();
        return false;
    }

    JNIEnv* env;
    jobject owner;
    jmethodID surfacesMethod = nullptr;
    jmethodID pointerMethod = nullptr;
    jmethodID backMethod = nullptr;
    jmethodID capabilitiesMethod = nullptr;
    jmethodID scaleMethod = nullptr;
    jmethodID failureMethod = nullptr;
};

struct Input {
    std::optional<XrPosef> aim;
    std::optional<XrPosef> grip;
    bool select = false;
    bool grab = false;
    bool back = false;
    float scale = 0;
    std::optional<Hit> hit;
};

struct Grab {
    int index;
    XrPosef relativePose;
    XrPosef startPose;
    float startScale;
};

class VrSession {
public:
    VrSession(JNIEnv* env, const JavaCallbacks& java, Commands& commands)
        : env(env), java(java), commands(commands) {}

    ~VrSession() {
        deactivate();
        for (auto tracker : handTrackers) {
            if (tracker) destroyHandTracker(tracker);
        }
        if (cursorSwapchain) xrDestroySwapchain(cursorSwapchain);
        if (videoSwapchain) xrDestroySwapchain(videoSwapchain);
        if (uiSwapchain) xrDestroySwapchain(uiSwapchain);
        // The runtime owns these Surface objects. Any local references expire with the JNI call.
        for (auto space : aimSpaces) if (space) xrDestroySpace(space);
        for (auto space : gripSpaces) if (space) xrDestroySpace(space);
        if (headSpace) xrDestroySpace(headSpace);
        if (localSpace) xrDestroySpace(localSpace);
        if (session) xrDestroySession(session);
        if (actionSet) xrDestroyActionSet(actionSet);
        if (instance) xrDestroyInstance(instance);
        if (display != EGL_NO_DISPLAY) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (pbuffer != EGL_NO_SURFACE) eglDestroySurface(display, pbuffer);
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
            eglTerminate(display);
        }
        if (activityRef) env->DeleteGlobalRef(activityRef);
    }

    void run(jobject activity) {
        initInstance(activity);
        if (commands.stop) return;
        initSession();
        initInput();
        createSurfaces();

        using Clock = std::chrono::steady_clock;
        const auto startupDeadline = Clock::now() + std::chrono::seconds(12);
        std::optional<Clock::time_point> stopDeadline;
        while (!finished) {
            pollEvents();
            if (finished) break;
            if (commands.stop) {
                deactivate();
                if (!running) break;
                if (!stopDeadline) {
                    check(xrRequestExitSession(session), "xrRequestExitSession");
                    stopDeadline = Clock::now() + std::chrono::seconds(2);
                }
                if (Clock::now() >= *stopDeadline) break;
            } else if (!hasStarted && Clock::now() >= startupDeadline) {
                throw std::runtime_error("OpenXR did not start an immersive session");
            }
            if (running && !stopDeadline) frame();
            else std::this_thread::sleep_for(std::chrono::milliseconds(8));
        }
    }

private:
    void initInstance(jobject activity) {
        JavaVM* vm = nullptr;
        if (env->GetJavaVM(&vm) != JNI_OK) throw std::runtime_error("Java VM is unavailable");
        activityRef = env->NewGlobalRef(activity);
        if (!activityRef) throw std::runtime_error("OpenXR could not retain the Android activity");

        XrLoaderInitInfoAndroidKHR loaderInfo{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
        loaderInfo.applicationVM = vm;
        loaderInfo.applicationContext = activityRef;
        const auto initialize = load<PFN_xrInitializeLoaderKHR>(XR_NULL_HANDLE, "xrInitializeLoaderKHR");
        check(initialize(reinterpret_cast<const XrLoaderInitInfoBaseHeaderKHR*>(&loaderInfo)),
              "xrInitializeLoaderKHR");

        uint32_t count = 0;
        check(xrEnumerateInstanceExtensionProperties(nullptr, 0, &count, nullptr), "Enumerate OpenXR extensions");
        std::vector<XrExtensionProperties> available(count, {XR_TYPE_EXTENSION_PROPERTIES});
        check(xrEnumerateInstanceExtensionProperties(nullptr, count, &count, available.data()),
              "Read OpenXR extensions");

        std::vector<const char*> enabled;
        const auto has = [&](const char* name) {
            return std::any_of(available.begin(), available.end(), [&](const auto& extension) {
                return std::strcmp(extension.extensionName, name) == 0;
            });
        };
        const auto optional = [&](const char* name) {
            if (!has(name)) return false;
            enabled.push_back(name);
            return true;
        };
        for (const char* name : {XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
                                 XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME,
                                 XR_KHR_ANDROID_SURFACE_SWAPCHAIN_EXTENSION_NAME}) {
            if (!optional(name)) throw std::runtime_error(std::string("OpenXR missing ") + name);
        }
        handAimEnabled = has(XR_EXT_HAND_TRACKING_EXTENSION_NAME) &&
                        has(XR_FB_HAND_TRACKING_AIM_EXTENSION_NAME);
        if (handAimEnabled) {
            optional(XR_EXT_HAND_TRACKING_EXTENSION_NAME);
            optional(XR_FB_HAND_TRACKING_AIM_EXTENSION_NAME);
        }
        canPanorama = optional(XR_KHR_COMPOSITION_LAYER_EQUIRECT2_EXTENSION_NAME);
        canCurve = optional(XR_KHR_COMPOSITION_LAYER_CYLINDER_EXTENSION_NAME);
        canFlip = optional(XR_FB_COMPOSITION_LAYER_IMAGE_LAYOUT_EXTENSION_NAME);
        touchPlusEnabled = optional(XR_META_TOUCH_CONTROLLER_PLUS_EXTENSION_NAME);
        touchProEnabled = optional(XR_FB_TOUCH_CONTROLLER_PRO_EXTENSION_NAME);
        const bool canQuerySurfaceSize = has(XR_FB_SWAPCHAIN_UPDATE_STATE_EXTENSION_NAME) &&
            has(XR_FB_SWAPCHAIN_UPDATE_STATE_ANDROID_SURFACE_EXTENSION_NAME);
        if (canQuerySurfaceSize) {
            optional(XR_FB_SWAPCHAIN_UPDATE_STATE_EXTENSION_NAME);
            optional(XR_FB_SWAPCHAIN_UPDATE_STATE_ANDROID_SURFACE_EXTENSION_NAME);
        }

        XrInstanceCreateInfoAndroidKHR androidInfo{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
        androidInfo.applicationVM = vm;
        androidInfo.applicationActivity = activityRef;
        XrInstanceCreateInfo info{XR_TYPE_INSTANCE_CREATE_INFO};
        info.next = &androidInfo;
        std::snprintf(info.applicationInfo.applicationName, XR_MAX_APPLICATION_NAME_SIZE, "Torsher Virtual Touch");
        info.applicationInfo.applicationVersion = 2;
        info.applicationInfo.apiVersion = XR_MAKE_VERSION(1, 0, 0);
        info.enabledExtensionCount = static_cast<uint32_t>(enabled.size());
        info.enabledExtensionNames = enabled.data();
        check(xrCreateInstance(&info, &instance), "xrCreateInstance");
        if (canQuerySurfaceSize) {
            getSwapchainState = load<PFN_xrGetSwapchainStateFB>(instance, "xrGetSwapchainStateFB");
        }
    }

    void initSession() {
        XrSystemGetInfo selection{XR_TYPE_SYSTEM_GET_INFO};
        selection.formFactor = XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;
        XrSystemId system = XR_NULL_SYSTEM_ID;
        check(xrGetSystem(instance, &selection, &system), "xrGetSystem");

        XrSystemHandTrackingPropertiesEXT handTracking{XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT};
        XrSystemProperties properties{XR_TYPE_SYSTEM_PROPERTIES};
        if (handAimEnabled) properties.next = &handTracking;
        check(xrGetSystemProperties(instance, system, &properties), "xrGetSystemProperties");
        handAimEnabled = handAimEnabled && handTracking.supportsHandTracking;
        if (properties.graphicsProperties.maxLayerCount < 3 ||
            properties.graphicsProperties.maxSwapchainImageWidth < kWidth ||
            properties.graphicsProperties.maxSwapchainImageHeight < kHeight) {
            throw std::runtime_error("OpenXR system cannot compose the cinema surfaces");
        }

        // Two video layers, shared controls and cursor need four compositor slots.
        canStereo = properties.graphicsProperties.maxLayerCount >= 4;
        // This backend only uses GLES. Quest's Android Surface producers have a
        // different Y origin from the GL cursor. Keep this default user-overridable.
        XrInstanceProperties runtime{XR_TYPE_INSTANCE_PROPERTIES};
        if (canFlip) check(xrGetInstanceProperties(instance, &runtime), "xrGetInstanceProperties");
        java.capabilities(canStereo, canPanorama, canCurve, canFlip,
                          canFlip && touchvr::questSurfaceFlip(runtime.runtimeName, properties.systemName));
        XrGraphicsRequirementsOpenGLESKHR requirements{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
        const auto getRequirements = load<PFN_xrGetOpenGLESGraphicsRequirementsKHR>(
            instance, "xrGetOpenGLESGraphicsRequirementsKHR");
        check(getRequirements(instance, system, &requirements), "xrGetOpenGLESGraphicsRequirementsKHR");

        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglCheck(display != EGL_NO_DISPLAY, "eglGetDisplay");
        eglCheck(eglInitialize(display, nullptr, nullptr) == EGL_TRUE, "eglInitialize");
        eglCheck(eglBindAPI(EGL_OPENGL_ES_API) == EGL_TRUE, "eglBindAPI");
        const EGLint configAttributes[] = {
            EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_NONE,
        };
        EGLint configs = 0;
        eglCheck(eglChooseConfig(display, configAttributes, &config, 1, &configs) == EGL_TRUE &&
                     configs > 0, "eglChooseConfig");

        const EGLint contextAttributes[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, contextAttributes);
        eglCheck(context != EGL_NO_CONTEXT, "eglCreateContext");
        const EGLint bufferAttributes[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
        pbuffer = eglCreatePbufferSurface(display, config, bufferAttributes);
        eglCheck(pbuffer != EGL_NO_SURFACE, "eglCreatePbufferSurface");
        eglCheck(eglMakeCurrent(display, pbuffer, pbuffer, context) == EGL_TRUE, "eglMakeCurrent");
        GLint major = 0;
        GLint minor = 0;
        glGetIntegerv(GL_MAJOR_VERSION, &major);
        glGetIntegerv(GL_MINOR_VERSION, &minor);
        if (XR_MAKE_VERSION(major, minor, 0) < requirements.minApiVersionSupported) {
            throw std::runtime_error("OpenGL ES version is below the OpenXR runtime requirement");
        }

        XrGraphicsBindingOpenGLESAndroidKHR graphics{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR};
        graphics.display = display;
        graphics.config = config;
        graphics.context = context;
        XrSessionCreateInfo sessionInfo{XR_TYPE_SESSION_CREATE_INFO};
        sessionInfo.next = &graphics;
        sessionInfo.systemId = system;
        check(xrCreateSession(instance, &sessionInfo, &session), "xrCreateSession");

        XrReferenceSpaceCreateInfo spaceInfo{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
        spaceInfo.poseInReferenceSpace = kIdentity;
        spaceInfo.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL;
        check(xrCreateReferenceSpace(session, &spaceInfo, &localSpace), "Create local space");
        spaceInfo.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_VIEW;
        check(xrCreateReferenceSpace(session, &spaceInfo, &headSpace), "Create head space");
    }

    XrPath path(const char* name) {
        XrPath result = XR_NULL_PATH;
        check(xrStringToPath(instance, name, &result), name);
        return result;
    }

    XrAction action(XrActionType type, const char* name, const char* label) {
        XrActionCreateInfo info{XR_TYPE_ACTION_CREATE_INFO};
        info.actionType = type;
        info.countSubactionPaths = static_cast<uint32_t>(hands.size());
        info.subactionPaths = hands.data();
        std::snprintf(info.actionName, XR_MAX_ACTION_NAME_SIZE, "%s", name);
        std::snprintf(info.localizedActionName, XR_MAX_LOCALIZED_ACTION_NAME_SIZE, "%s", label);
        XrAction result = XR_NULL_HANDLE;
        check(xrCreateAction(actionSet, &info, &result), name);
        return result;
    }

    void suggest(const char* profile, const std::vector<XrActionSuggestedBinding>& bindings) {
        XrInteractionProfileSuggestedBinding info{XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING};
        info.interactionProfile = path(profile);
        info.countSuggestedBindings = static_cast<uint32_t>(bindings.size());
        info.suggestedBindings = bindings.data();
        const auto result = xrSuggestInteractionProfileBindings(instance, &info);
        if (result == XR_ERROR_PATH_UNSUPPORTED) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag, "OpenXR interaction profile unavailable: %s", profile);
            return;
        }
        check(result, profile);
    }

    void initInput() {
        XrActionSetCreateInfo setInfo{XR_TYPE_ACTION_SET_CREATE_INFO};
        std::snprintf(setInfo.actionSetName, XR_MAX_ACTION_SET_NAME_SIZE, "cinema");
        std::snprintf(setInfo.localizedActionSetName, XR_MAX_LOCALIZED_ACTION_SET_NAME_SIZE, "Cinema");
        check(xrCreateActionSet(instance, &setInfo, &actionSet), "xrCreateActionSet");

        constexpr std::array handNames{"/user/hand/left", "/user/hand/right"};
        for (size_t i = 0; i < hands.size(); ++i) hands[i] = path(handNames[i]);
        aimAction = action(XR_ACTION_TYPE_POSE_INPUT, "aim", "Point");
        gripAction = action(XR_ACTION_TYPE_POSE_INPUT, "grip", "Hold pose");
        triggerAction = action(XR_ACTION_TYPE_FLOAT_INPUT, "trigger", "Select with trigger");
        selectAction = action(XR_ACTION_TYPE_BOOLEAN_INPUT, "select", "Select");
        grabAction = action(XR_ACTION_TYPE_FLOAT_INPUT, "grab", "Move screen");
        scaleAction = action(XR_ACTION_TYPE_VECTOR2F_INPUT, "scale", "Resize screen");
        backAction = action(XR_ACTION_TYPE_BOOLEAN_INPUT, "back", "Back");

        std::vector<XrActionSuggestedBinding> touch;
        std::vector<XrActionSuggestedBinding> simple;
        for (size_t i = 0; i < hands.size(); ++i) {
            const std::string input = std::string(handNames[i]) + "/input/";
            const auto binding = [&](XrAction action, const char* component) {
                return XrActionSuggestedBinding{action, path((input + component).c_str())};
            };
            const auto aim = binding(aimAction, "aim/pose");
            const auto grip = binding(gripAction, "grip/pose");
            touch.insert(touch.end(), {aim, grip, binding(triggerAction, "trigger/value"),
                                       binding(grabAction, "squeeze/value"), binding(scaleAction, "thumbstick"),
                                       binding(backAction, i == 0 ? "y/click" : "b/click")});
            simple.insert(simple.end(), {aim, grip, binding(selectAction, "select/click"),
                                         binding(backAction, "menu/click")});
        }
        suggest("/interaction_profiles/oculus/touch_controller", touch);
        if (touchPlusEnabled) suggest("/interaction_profiles/meta/touch_controller_plus", touch);
        if (touchProEnabled) suggest("/interaction_profiles/facebook/touch_controller_pro", touch);
        suggest("/interaction_profiles/khr/simple_controller", simple);

        for (size_t i = 0; i < hands.size(); ++i) {
            XrActionSpaceCreateInfo space{XR_TYPE_ACTION_SPACE_CREATE_INFO};
            space.subactionPath = hands[i];
            space.poseInActionSpace = kIdentity;
            space.action = aimAction;
            check(xrCreateActionSpace(session, &space, &aimSpaces[i]), "Create aim space");
            space.action = gripAction;
            check(xrCreateActionSpace(session, &space, &gripSpaces[i]), "Create grip space");
        }

        XrSessionActionSetsAttachInfo attach{XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO};
        attach.countActionSets = 1;
        attach.actionSets = &actionSet;
        check(xrAttachSessionActionSets(session, &attach), "xrAttachSessionActionSets");

        if (handAimEnabled) initHandTracking();
    }

    void initHandTracking() {
        try {
            const auto create = load<PFN_xrCreateHandTrackerEXT>(instance, "xrCreateHandTrackerEXT");
            destroyHandTracker = load<PFN_xrDestroyHandTrackerEXT>(instance, "xrDestroyHandTrackerEXT");
            locateHandJoints = load<PFN_xrLocateHandJointsEXT>(instance, "xrLocateHandJointsEXT");
            XrHandTrackerCreateInfoEXT info{XR_TYPE_HAND_TRACKER_CREATE_INFO_EXT};
            info.handJointSet = XR_HAND_JOINT_SET_DEFAULT_EXT;
            for (size_t i = 0; i < handTrackers.size(); ++i) {
                info.hand = i == 0 ? XR_HAND_LEFT_EXT : XR_HAND_RIGHT_EXT;
                check(create(session, &info, &handTrackers[i]), "xrCreateHandTrackerEXT");
            }
        } catch (const std::exception& error) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag, "Hand input unavailable: %s", error.what());
        }
    }

    void createSurfaces() {
        const auto create = load<PFN_xrCreateSwapchainAndroidSurfaceKHR>(
            instance, "xrCreateSwapchainAndroidSurfaceKHR");
        XrSwapchainCreateInfo info{XR_TYPE_SWAPCHAIN_CREATE_INFO};
        // Android Surface swapchains require zero format, sampleCount, faceCount, arraySize and mipCount.
        info.width = kWidth;
        info.height = kHeight;
        check(create(session, &info, &videoSwapchain, &videoSurface), "Create decoder surface");
        check(create(session, &info, &uiSwapchain, &uiSurface), "Create interface surface");
        if (!videoSurface || !uiSurface) throw std::runtime_error("OpenXR did not return Android surfaces");
        createCursor();
    }

    void createCursor() {
        uint32_t count = 0;
        check(xrEnumerateSwapchainFormats(session, 0, &count, nullptr), "Enumerate OpenXR pixel formats");
        std::vector<int64_t> formats(count);
        check(xrEnumerateSwapchainFormats(session, count, &count, formats.data()), "Read OpenXR pixel formats");
        const auto format = std::find_if(formats.begin(), formats.end(), [](const auto value) {
            return value == GL_RGBA8 || value == GL_SRGB8_ALPHA8;
        });
        if (format == formats.end()) throw std::runtime_error("OpenXR has no transparent cursor format");

        XrSwapchainCreateInfo create{XR_TYPE_SWAPCHAIN_CREATE_INFO};
        create.createFlags = XR_SWAPCHAIN_CREATE_STATIC_IMAGE_BIT;
        create.usageFlags = XR_SWAPCHAIN_USAGE_SAMPLED_BIT | XR_SWAPCHAIN_USAGE_TRANSFER_DST_BIT;
        create.format = *format;
        create.sampleCount = 1;
        create.width = kCursorPixels;
        create.height = kCursorPixels;
        create.faceCount = 1;
        create.arraySize = 1;
        create.mipCount = 1;
        check(xrCreateSwapchain(session, &create, &cursorSwapchain), "Create cursor swapchain");

        check(xrEnumerateSwapchainImages(cursorSwapchain, 0, &count, nullptr), "Enumerate cursor images");
        std::vector<XrSwapchainImageOpenGLESKHR> images(count, {XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});
        check(xrEnumerateSwapchainImages(cursorSwapchain, count, &count,
                                        reinterpret_cast<XrSwapchainImageBaseHeader*>(images.data())),
              "Read cursor images");
        uint32_t index = 0;
        XrSwapchainImageAcquireInfo acquire{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
        check(xrAcquireSwapchainImage(cursorSwapchain, &acquire, &index), "Acquire cursor image");
        XrSwapchainImageWaitInfo wait{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
        wait.timeout = XR_INFINITE_DURATION;
        check(xrWaitSwapchainImage(cursorSwapchain, &wait), "Wait for cursor image");

        // A yellow spot with a dark rim remains visible over both bright video and the black room.
        std::array<uint8_t, kCursorPixels * kCursorPixels * 4> pixels{};
        for (int y = 0; y < kCursorPixels; ++y) {
            for (int x = 0; x < kCursorPixels; ++x) {
                const auto radius = std::hypot(x - 15.5f, y - 15.5f);
                const auto alpha = static_cast<uint8_t>(255 * std::clamp(14.5f - radius, 0.0f, 1.0f));
                const auto offset = static_cast<size_t>((y * kCursorPixels + x) * 4);
                if (radius < 10.5f) {
                    pixels[offset] = 255;
                    pixels[offset + 1] = 217;
                    pixels[offset + 2] = 58;
                }
                pixels[offset + 3] = alpha;
            }
        }
        glBindTexture(GL_TEXTURE_2D, images.at(index).image);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, kCursorPixels, kCursorPixels, GL_RGBA,
                        GL_UNSIGNED_BYTE, pixels.data());
        glBindTexture(GL_TEXTURE_2D, 0);
        glFlush();
        if (glGetError() != GL_NO_ERROR) throw std::runtime_error("OpenGL ES could not upload the cursor");
        XrSwapchainImageReleaseInfo release{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
        check(xrReleaseSwapchainImage(cursorSwapchain, &release), "Release cursor image");
    }

    void pollEvents() {
        XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};
        XrResult result;
        while ((result = xrPollEvent(instance, &event)) == XR_SUCCESS) {
            if (event.type == XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING) {
                throw std::runtime_error("OpenXR runtime is shutting down");
            }
            if (event.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
                const auto& change = reinterpret_cast<const XrEventDataSessionStateChanged&>(event);
                if (change.session == session) stateChanged(change.state);
            }
            if (event.type == XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
                const auto& change = reinterpret_cast<const XrEventDataReferenceSpaceChangePending&>(event);
                if (change.session == session && change.referenceSpaceType == XR_REFERENCE_SPACE_TYPE_LOCAL) {
                    pendingOriginChange = change;
                }
            }
            if (finished) return;
            event = {XR_TYPE_EVENT_DATA_BUFFER};
        }
        if (result != XR_EVENT_UNAVAILABLE) check(result, "xrPollEvent");
    }

    void stateChanged(XrSessionState state) {
        switch (state) {
            case XR_SESSION_STATE_READY: {
                if (commands.stop) {
                    finished = true;
                    break;
                }
                XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO};
                begin.primaryViewConfigurationType = kViewConfiguration;
                check(xrBeginSession(session, &begin), "xrBeginSession");
                running = true;
                hasStarted = true;
                break;
            }
            case XR_SESSION_STATE_STOPPING:
                deactivate();
                check(xrEndSession(session), "xrEndSession");
                running = false;
                finished = commands.stop;
                break;
            case XR_SESSION_STATE_EXITING:
                deactivate();
                finished = true;
                if (!commands.stop) throw std::runtime_error("OpenXR closed the immersive session");
                break;
            case XR_SESSION_STATE_LOSS_PENDING:
                throw std::runtime_error("OpenXR lost the immersive session");
            default:
                break;
        }

        focused = state == XR_SESSION_STATE_FOCUSED;
        if (!focused) clearInput();
        const bool visible = focused || state == XR_SESSION_STATE_VISIBLE;
        if (visible && !surfacesAttached && !commands.stop) {
            surfacesAttached = true;
            if (!java.surfaces(videoSurface, uiSurface)) {
                throw std::runtime_error("Could not attach the immersive Android surfaces");
            }
        } else if (!visible) {
            deactivate();
        }
    }

    void clearInput() {
        cancelTouch();
        endHover();
        if (grab) {
            panel = grab->startPose;
            panelScale = grab->startScale;
            grab.reset();
        }
        cursor.reset();
        inputReady = false;
    }

    void deactivate() {
        clearInput();
        if (surfacesAttached) {
            surfacesAttached = false;
            java.surfaces(nullptr, nullptr);
        }
    }

    Settings settings() {
        std::scoped_lock lock(commands.mutex);
        if (commands.settings.recenter) {
            recenterPending = true;
            commands.settings.recenter = false;
        }
        return commands.settings;
    }

    std::optional<XrPosef> locate(XrSpace space, XrTime time, XrSpaceLocationFlags required) {
        XrSpaceLocation location{XR_TYPE_SPACE_LOCATION};
        const auto result = xrLocateSpace(space, localSpace, time, &location);
        if (XR_SUCCEEDED(result) && (location.locationFlags & required) == required) return location.pose;
        return {};
    }

    std::optional<touchvr::ViewOutlines> projectViews(XrTime time, XrPosef screen) {
        XrViewLocateInfo info{XR_TYPE_VIEW_LOCATE_INFO};
        info.viewConfigurationType = kViewConfiguration;
        info.displayTime = time;
        info.space = localSpace;
        XrViewState state{XR_TYPE_VIEW_STATE};
        std::array<XrView, 2> views{};
        for (auto& view : views) view.type = XR_TYPE_VIEW;
        uint32_t count = 0;
        check(xrLocateViews(session, &info, &state, views.size(), &count, views.data()), "xrLocateViews");
        constexpr auto valid = XR_VIEW_STATE_ORIENTATION_VALID_BIT | XR_VIEW_STATE_POSITION_VALID_BIT;
        if (count != views.size() || (state.viewStateFlags & valid) != valid) return {};

        const auto worldToScreen = inverse(screen);
        touchvr::ViewOutlines outlines{};
        for (std::size_t eye = 0; eye < views.size(); ++eye) {
            const auto view = compose(worldToScreen, views[eye].pose);
            const auto fov = views[eye].fov;
            const float left = std::tan(fov.angleLeft);
            const float right = std::tan(fov.angleRight);
            const float down = std::tan(fov.angleDown);
            const float up = std::tan(fov.angleUp);
            const std::array rays{XrVector3f{left, down, -1}, XrVector3f{right, down, -1},
                                  XrVector3f{right, up, -1}, XrVector3f{left, up, -1}};
            if (!(view.position.z > 0)) return {};
            for (std::size_t corner = 0; corner < rays.size(); ++corner) {
                const auto ray = rotate(view.orientation, rays[corner]);
                if (!(ray.z < -0.0001f)) return {};
                const auto point = view.position + ray * (-view.position.z / ray.z);
                if (!(std::isfinite(point.x) && std::isfinite(point.y))) return {};
                outlines[eye][corner] = {point.x, point.y};
            }
        }
        if (!(touchvr::viewSize(outlines, kPanelAspect, touchvr::Framing::Fit).width > 0)) return {};
        return outlines;
    }

    void updatePanel(XrTime time, const Settings& configuration) {
        if (pendingOriginChange && time >= pendingOriginChange->changeTime) {
            clearInput();
            if (panelPlaced && pendingOriginChange->poseValid) {
                const auto previousToCurrent = inverse(pendingOriginChange->poseInPreviousSpace);
                panel = compose(previousToCurrent, panel);
                const auto right = rotate(previousToCurrent.orientation, horizontalRight);
                const XrVector3f horizontal{right.x, 0, right.z};
                if (dot(horizontal, horizontal) > 0.01f) horizontalRight = normalize(horizontal);
            } else {
                recenterPending = true;
            }
            pendingOriginChange.reset();
        }
        const bool nextCurve = canCurve && configuration.projection == Projection::Curved;
        const bool nextPanorama = canPanorama && (configuration.projection == Projection::HalfSphere ||
                                                 configuration.projection == Projection::Sphere);
        const bool nextViewFramed = configuration.projection == Projection::Fill ||
                                    configuration.projection == Projection::Fit;
        if (nextCurve != curved || nextPanorama != panorama || nextViewFramed != viewFramed) clearInput();
        if (nextViewFramed != viewFramed) {
            recenterPending = recenterPending || nextViewFramed;
            viewOutlines.reset();
        }
        curved = nextCurve;
        panorama = nextPanorama;
        viewFramed = nextViewFramed;
        if (configuredScale != configuration.scale) {
            configuredScale = panelScale = configuration.scale;
            if (grab) grab->startScale = panelScale;
        }

        auto head = locate(headSpace, time, kPoseValid);
        if (!head) return;
        const auto forward = rotate(head->orientation, {0, 0, -1});
        const auto right = cross(forward, {0, 1, 0});
        if (dot(right, right) > 0.01f) horizontalRight = normalize(right);
        if (recenterPending) {
            const XrPosef centered{screenOrientation(forward, horizontalRight),
                                   head->position + forward * kPanelDistance};
            if (viewFramed) {
                // Cache the optical footprint at placement so the screen stays fixed as the head moves.
                const auto outlines = projectViews(time, centered);
                if (!outlines) return;
                viewOutlines = outlines;
            }
            clearInput();
            panel = centered;
            panelPlaced = true;
            recenterPending = false;
        }
    }

    XrExtent2Df panelSize() const {
        float width = kPanelWidth * (viewFramed ? 1 : panelScale);
        if (viewOutlines) {
            const auto visible = touchvr::viewSize(*viewOutlines, kPanelAspect, touchvr::Framing::Fit);
            width = std::min(width, visible.width * kOverlayViewFraction);
        }
        return {width, width / kPanelAspect};
    }

    XrExtent2Df videoSize(const Settings& configuration, XrExtent2Df overlay, float aspect) const {
        if (viewOutlines) {
            const auto framing = configuration.projection == Projection::Fill ?
                touchvr::Framing::Fill : touchvr::Framing::Fit;
            const auto size = touchvr::viewSize(*viewOutlines, aspect, framing);
            return {size.width, size.height};
        }
        const float width = std::min(overlay.width, overlay.height * aspect);
        return {width, width / aspect};
    }

    touchvr::ImageSize videoImageSize(touchvr::ImageSize decoded) const {
        if (!getSwapchainState) return decoded;
        // The runtime's logical imageRect extent can differ from the producer's buffer size.
        XrSwapchainStateAndroidSurfaceDimensionsFB dimensions{XR_TYPE_SWAPCHAIN_STATE_ANDROID_SURFACE_DIMENSIONS_FB};
        if (getSwapchainState(videoSwapchain, reinterpret_cast<XrSwapchainStateBaseHeaderFB*>(&dimensions)) != XR_SUCCESS) {
            return decoded;
        }
        return touchvr::imageSize(decoded, dimensions.width, dimensions.height);
    }

    float readFloat(XrAction action, XrPath hand) {
        XrActionStateGetInfo get{XR_TYPE_ACTION_STATE_GET_INFO};
        get.action = action;
        get.subactionPath = hand;
        XrActionStateFloat state{XR_TYPE_ACTION_STATE_FLOAT};
        return XR_SUCCEEDED(xrGetActionStateFloat(session, &get, &state)) && state.isActive
            ? state.currentState : 0.0f;
    }

    bool readButton(XrAction action, XrPath hand) {
        XrActionStateGetInfo get{XR_TYPE_ACTION_STATE_GET_INFO};
        get.action = action;
        get.subactionPath = hand;
        XrActionStateBoolean state{XR_TYPE_ACTION_STATE_BOOLEAN};
        return XR_SUCCEEDED(xrGetActionStateBoolean(session, &get, &state)) && state.isActive &&
               state.currentState;
    }

    float readScale(XrPath hand) {
        XrActionStateGetInfo get{XR_TYPE_ACTION_STATE_GET_INFO};
        get.action = scaleAction;
        get.subactionPath = hand;
        XrActionStateVector2f state{XR_TYPE_ACTION_STATE_VECTOR2F};
        if (XR_FAILED(xrGetActionStateVector2f(session, &get, &state)) || !state.isActive) return 0;
        const auto y = state.currentState.y;
        const auto amount = std::abs(y);
        return amount > 0.2f ? std::copysign((amount - 0.2f) / 0.8f, y) : 0;
    }

    Input readController(size_t index, XrTime time) {
        Input input;
        const auto hand = hands[index];
        input.aim = locate(aimSpaces[index], time, kPoseTracked);
        input.grip = locate(gripSpaces[index], time, kPoseTracked);
        input.select = readButton(selectAction, hand) ||
                       pressed(readFloat(triggerAction, hand), lastInput[index].select);
        input.grab = pressed(readFloat(grabAction, hand), lastInput[index].grab);
        input.back = readButton(backAction, hand);
        if (input.grab) input.scale = readScale(hand);
        return input;
    }

    Input readHand(size_t index, XrTime time) {
        Input input;
        if (!handTrackers[index]) return input;
        XrHandJointsLocateInfoEXT info{XR_TYPE_HAND_JOINTS_LOCATE_INFO_EXT};
        info.baseSpace = localSpace;
        info.time = time;
        XrHandTrackingAimStateFB aim{XR_TYPE_HAND_TRACKING_AIM_STATE_FB};
        std::array<XrHandJointLocationEXT, XR_HAND_JOINT_COUNT_EXT> joints{};
        XrHandJointLocationsEXT result{XR_TYPE_HAND_JOINT_LOCATIONS_EXT};
        result.next = &aim;
        result.jointCount = static_cast<uint32_t>(joints.size());
        result.jointLocations = joints.data();
        if (XR_SUCCEEDED(locateHandJoints(handTrackers[index], &info, &result)) && result.isActive) {
            const auto reserved = XR_HAND_TRACKING_AIM_SYSTEM_GESTURE_BIT_FB | XR_HAND_TRACKING_AIM_MENU_PRESSED_BIT_FB;
            input.select = (aim.status & XR_HAND_TRACKING_AIM_INDEX_PINCHING_BIT_FB) != 0;
            if ((aim.status & XR_HAND_TRACKING_AIM_VALID_BIT_FB) && !(aim.status & reserved)) {
                input.aim = aim.aimPose;
            }
        }
        return input;
    }

    void cancelTouch() {
        if (pointer >= 0) {
            pointer = -1;
            java.pointer(3, touch);
        }
    }

    void endHover() {
        if (hover) java.pointer(10, *hover); // ACTION_HOVER_EXIT
        hover.reset();
    }

    void updateInput(const XrFrameState& frameState, bool browsing) {
        XrActiveActionSet active{actionSet, XR_NULL_PATH};
        XrActionsSyncInfo sync{XR_TYPE_ACTIONS_SYNC_INFO};
        sync.countActiveActionSets = 1;
        sync.activeActionSets = &active;
        const auto synced = xrSyncActions(session, &sync);
        if (synced == XR_SESSION_NOT_FOCUSED) {
            clearInput();
            return;
        }
        check(synced, "xrSyncActions");

        std::array<Input, 4> input;
        for (size_t i = 0; i < hands.size(); ++i) {
            input[i] = readController(i, frameState.predictedDisplayTime);
            input[i + hands.size()] = readHand(i, frameState.predictedDisplayTime);
        }
        const auto currentSize = panelSize();
        for (auto& device : input) {
            if (device.aim) device.hit = intersect(*device.aim, panel, currentSize, curved);
        }

        if (inputReady) {
            const float seconds = std::clamp(frameState.predictedDisplayPeriod * 1.0e-9f, 0.0f, 0.05f);
            updateGestures(input, seconds);
        }
        inputReady = true;

        cursor.reset();
        if (pointer >= 0) {
            cursor = touch;
        } else {
            constexpr std::array order{1, 0, 3, 2};
            for (auto i : order) {
                if (!input[i].aim) continue;
                const auto hit = intersect(*input[i].aim, panel, panelSize(), curved);
                if (inside(hit)) {
                    cursor = hit;
                    break;
                }
            }
        }
        // Only the in-cinema shelf needs Android hover events. Keep the ray at
        // headset refresh rate without scheduling a UI task on each video frame.
        if (!browsing || grab || pointer >= 0 || !cursor) {
            endHover();
        } else if (!hover || (frameState.predictedDisplayTime - lastHover >= 33000000 &&
                   (std::abs(cursor->x - hover->x) + std::abs(cursor->y - hover->y)) > 0.001f)) {
            java.pointer(hover ? 7 : 9, *cursor); // ACTION_HOVER_MOVE / ENTER
            lastHover = frameState.predictedDisplayTime;
            hover = cursor;
        }
        lastInput = input;
    }

    void updateGestures(const std::array<Input, 4>& input, float seconds) {
        for (size_t i = 0; i < input.size(); ++i) {
            if (input[i].back && !lastInput[i].back) {
                clearInput();
                java.back();
                return;
            }
        }

        if (grab) {
            const auto& device = input[grab->index];
            if (!device.grip) {
                panel = grab->startPose;
                panelScale = grab->startScale;
                grab.reset();
            } else if (!device.grab) {
                if (panelScale != grab->startScale) java.scaleChanged(panelScale);
                grab.reset();
            } else {
                panel = compose(*device.grip, grab->relativePose);
                if (!panorama && !viewFramed) {
                    panelScale = std::clamp(panelScale * std::exp(device.scale * seconds), kMinScale, kMaxScale);
                }
            }
            return;
        }

        if (pointer >= 0) {
            const auto& device = input[pointer];
            if (!device.aim) {
                cancelTouch();
            } else if (!device.select) {
                if (device.hit) {
                    touch = device.hit->clamped();
                    pointer = -1;
                    java.pointer(1, touch);
                } else {
                    cancelTouch();
                }
            } else if (device.hit) {
                const auto hit = device.hit->clamped();
                if (std::abs(hit.x - touch.x) + std::abs(hit.y - touch.y) > 0.001f) {
                    touch = hit;
                    java.pointer(2, touch);
                }
            }
            return;
        }

        constexpr std::array order{1, 0, 3, 2};
        for (auto i : order) {
            const auto& device = input[i];
            if (!inside(device.hit) || !lastInput[i].aim) continue;
            if (device.grab && !lastInput[i].grab && device.grip) {
                grab = Grab{i, compose(inverse(*device.grip), panel), panel, panelScale};
                return;
            }
            if (device.select && !lastInput[i].select) {
                endHover();
                pointer = i;
                touch = *device.hit;
                java.pointer(0, touch);
                return;
            }
        }
    }

    XrCompositionLayerQuad quad(XrSwapchain swapchain, int32_t width, int32_t height,
                                XrPosef pose, XrExtent2Df size, XrCompositionLayerFlags flags) {
        XrCompositionLayerQuad layer{XR_TYPE_COMPOSITION_LAYER_QUAD};
        layer.layerFlags = flags;
        layer.space = localSpace;
        layer.eyeVisibility = XR_EYE_VISIBILITY_BOTH;
        layer.subImage = {swapchain, {{0, 0}, {width, height}}, 0};
        layer.pose = pose;
        layer.size = size;
        return layer;
    }

    XrPosef cylinderCenter() const {
        return compose(panel, {{0, 0, 0, 1}, {0, 0, kPanelDistance}});
    }

    XrCompositionLayerCylinderKHR cylinder(const XrCompositionLayerQuad& source) const {
        XrCompositionLayerCylinderKHR layer{XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR};
        layer.next = source.next;
        layer.layerFlags = source.layerFlags;
        layer.space = source.space;
        layer.eyeVisibility = source.eyeVisibility;
        layer.subImage = source.subImage;
        layer.pose = cylinderCenter();
        layer.pose.orientation = source.pose.orientation;
        layer.radius = kPanelDistance;
        layer.centralAngle = source.size.width / layer.radius;
        layer.aspectRatio = source.size.width / source.size.height;
        return layer;
    }

    XrPosef cursorPose(Hit hit, XrExtent2Df size) const {
        const float x = (hit.x - 0.5f) * size.width;
        const float y = (0.5f - hit.y) * size.height;
        XrPosef offset = kIdentity;
        offset.position = {x, y, 0.001f};
        if (curved) {
            const float angle = x / kPanelDistance;
            offset.orientation = {0, -std::sin(angle / 2), 0, std::cos(angle / 2)};
            offset.position = {std::sin(angle) * (kPanelDistance - 0.001f), y,
                               kPanelDistance - std::cos(angle) * (kPanelDistance - 0.001f)};
        }
        return compose(panel, offset);
    }

    void frame() {
        XrFrameWaitInfo wait{XR_TYPE_FRAME_WAIT_INFO};
        XrFrameState state{XR_TYPE_FRAME_STATE};
        check(xrWaitFrame(session, &wait, &state), "xrWaitFrame");
        XrFrameBeginInfo begin{XR_TYPE_FRAME_BEGIN_INFO};
        check(xrBeginFrame(session, &begin), "xrBeginFrame");

        // Keep all layer storage alive until xrEndFrame. Both eyes share a single decoder.
        std::array<XrCompositionLayerQuad, 4> quads;
        std::array<XrCompositionLayerCylinderKHR, 3> cylinders;
        std::array<XrCompositionLayerEquirect2KHR, 2> spheres;
        const XrCompositionLayerImageLayoutFB flip{
            XR_TYPE_COMPOSITION_LAYER_IMAGE_LAYOUT_FB, nullptr, XR_COMPOSITION_LAYER_IMAGE_LAYOUT_VERTICAL_FLIP_BIT_FB,
        };
        std::array<const XrCompositionLayerBaseHeader*, 4> headers;
        uint32_t count = 0;
        const auto push = [&](const auto& layer) {
            headers[count++] = reinterpret_cast<const XrCompositionLayerBaseHeader*>(&layer);
        };
        const auto screen = [&](const XrCompositionLayerQuad& layer) {
            if (curved) push(cylinders[count] = cylinder(layer));
            else push(quads[count] = layer);
        };
        XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};
        end.displayTime = state.predictedDisplayTime;
        end.environmentBlendMode = XR_ENVIRONMENT_BLEND_MODE_OPAQUE;

        // Once a frame begins, pair it with xrEndFrame even if input processing fails.
        try {
            if (state.shouldRender && surfacesAttached && !commands.stop) {
                const auto configuration = settings();
                updatePanel(state.predictedDisplayTime, configuration);
                if (focused && panelPlaced) updateInput(state, configuration.browsing);
                if (panelPlaced) {
                    const auto size = panelSize();
                    const bool uiFlip = canFlip && configuration.surfaceFlip;
                    if (configuration.videoVisible) {
                        // File correction composes with the runtime fix and never changes the controls.
                        const bool videoFlip = canFlip && (uiFlip != (configuration.orientation == Orientation::FlipY));
                        const auto orient = [&](auto& layer) {
                            if (videoFlip) layer.next = &flip;
                            if (configuration.orientation == Orientation::Rotate180) {
                                layer.pose.orientation = layer.pose.orientation * XrQuaternionf{0, 0, 1, 0};
                            }
                        };
                        const int stereo = canStereo ? configuration.stereo : 0;
                        const float aspect = touchvr::eyeAspect(configuration.aspect, stereo, configuration.full);
                        const auto videoExtent = videoSize(configuration, size, aspect);
                        const auto imageSize = videoImageSize(configuration.decodedSize);
                        for (int eye = 0; eye < (stereo ? 2 : 1); ++eye) {
                            const auto rect = touchvr::crop(imageSize, stereo, configuration.swap, eye, videoFlip);
                            const auto visibility = stereo == 0 ? XR_EYE_VISIBILITY_BOTH :
                                (eye == 0 ? XR_EYE_VISIBILITY_LEFT : XR_EYE_VISIBILITY_RIGHT);
                            const XrSwapchainSubImage image{videoSwapchain,
                                {{rect.x, rect.y}, {rect.width, rect.height}}, 0};
                            if (panorama) {
                                auto& sphere = spheres[eye];
                                sphere = {XR_TYPE_COMPOSITION_LAYER_EQUIRECT2_KHR};
                                sphere.space = localSpace;
                                sphere.eyeVisibility = visibility;
                                sphere.subImage = image;
                                sphere.pose = cylinderCenter();
                                sphere.radius = 0; // Infinite distance. Only head rotation changes the view.
                                sphere.centralHorizontalAngle =
                                    configuration.projection == Projection::HalfSphere ? kPi : 2 * kPi;
                                sphere.upperVerticalAngle = kPi / 2;
                                sphere.lowerVerticalAngle = -kPi / 2;
                                orient(sphere);
                                push(sphere);
                            } else {
                                auto video = quad(videoSwapchain, rect.width, rect.height, panel,
                                                  videoExtent, 0);
                                video.eyeVisibility = visibility;
                                video.subImage = image;
                                orient(video);
                                screen(video);
                            }
                        }
                    }
                    const auto alpha = XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT;
                    auto controls = quad(uiSwapchain, kWidth, kHeight, panel, size, alpha);
                    if (uiFlip) controls.next = &flip;
                    screen(controls);
                    // The separate GL cursor and top-left Android input already share panel coordinates.
                    if (cursor) {
                        quads[count] = quad(cursorSwapchain, kCursorPixels, kCursorPixels,
                                            cursorPose(*cursor, size), {0.025f, 0.025f}, alpha);
                        push(quads[count]);
                    }
                }
            }
        } catch (...) {
            xrEndFrame(session, &end);
            throw;
        }

        end.layerCount = count;
        end.layers = count > 0 ? headers.data() : nullptr;
        const auto result = xrEndFrame(session, &end);
        // A producer can be attached while its first buffer is still in flight to the compositor.
        if (result == XR_ERROR_LAYER_INVALID && surfacesAttached) {
            const auto now = std::chrono::steady_clock::now();
            if (!invalidLayerSince) invalidLayerSince = now;
            if (now - *invalidLayerSince < std::chrono::seconds(1)) return;
        }
        invalidLayerSince.reset();
        check(result, "xrEndFrame");
    }

    JNIEnv* env;
    const JavaCallbacks& java;
    Commands& commands;
    jobject activityRef = nullptr;
    XrInstance instance = XR_NULL_HANDLE;
    XrSession session = XR_NULL_HANDLE;
    XrSpace localSpace = XR_NULL_HANDLE;
    XrSpace headSpace = XR_NULL_HANDLE;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface pbuffer = EGL_NO_SURFACE;

    bool touchPlusEnabled = false;
    bool touchProEnabled = false;
    bool handAimEnabled = false;
    bool canStereo = false;
    bool canFlip = false;
    bool canPanorama = false;
    bool canCurve = false;
    bool curved = false;
    bool panorama = false;
    bool viewFramed = false;
    bool focused = false;
    bool running = false;
    bool hasStarted = false;
    bool finished = false;
    bool surfacesAttached = false;
    jobject videoSurface = nullptr;
    jobject uiSurface = nullptr;
    XrSwapchain videoSwapchain = XR_NULL_HANDLE;
    XrSwapchain uiSwapchain = XR_NULL_HANDLE;
    XrSwapchain cursorSwapchain = XR_NULL_HANDLE;
    PFN_xrGetSwapchainStateFB getSwapchainState = nullptr;

    XrActionSet actionSet = XR_NULL_HANDLE;
    XrAction aimAction = XR_NULL_HANDLE;
    XrAction gripAction = XR_NULL_HANDLE;
    XrAction triggerAction = XR_NULL_HANDLE;
    XrAction selectAction = XR_NULL_HANDLE;
    XrAction grabAction = XR_NULL_HANDLE;
    XrAction scaleAction = XR_NULL_HANDLE;
    XrAction backAction = XR_NULL_HANDLE;
    std::array<XrPath, 2> hands{};
    std::array<XrSpace, 2> aimSpaces{};
    std::array<XrSpace, 2> gripSpaces{};
    std::array<XrHandTrackerEXT, 2> handTrackers{};
    PFN_xrDestroyHandTrackerEXT destroyHandTracker = nullptr;
    PFN_xrLocateHandJointsEXT locateHandJoints = nullptr;

    bool inputReady = false;
    std::array<Input, 4> lastInput{};
    int pointer = -1;
    Hit touch{};
    std::optional<Hit> hover;
    XrTime lastHover = 0;
    std::optional<Grab> grab;
    std::optional<Hit> cursor;
    bool recenterPending = true;
    bool panelPlaced = false;
    XrPosef panel = kIdentity;
    std::optional<touchvr::ViewOutlines> viewOutlines;
    XrVector3f horizontalRight{1, 0, 0};
    float panelScale = 1;
    float configuredScale = 1;
    std::optional<XrEventDataReferenceSpaceChangePending> pendingOriginChange;
    std::optional<std::chrono::steady_clock::time_point> invalidLayerSince;
};
} // namespace

extern "C" JNIEXPORT void JNICALL
Java_app_torsher_androidtv_VrSession_run(JNIEnv* env, jobject owner, jobject activity) {
    const JavaCallbacks java(env, owner);
    if (!java.valid()) return;

    std::shared_ptr<Commands> commands;
    try {
        commands = requestFor(env, owner);
        if (!commands || commands->started.exchange(true) || commands->stop) return;
        std::unique_lock lock(runtimeMutex, std::defer_lock);
        while (!lock.try_lock()) {
            if (commands->stop) return;
            std::this_thread::sleep_for(std::chrono::milliseconds(8));
        }
        if (!commands->stop) VrSession(env, java, *commands).run(activity);
    } catch (const std::exception& error) {
        if (!commands || !commands->stop) java.failure(error.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_torsher_androidtv_VrSession_stop(JNIEnv* env, jobject owner) {
    try {
        const auto commands = requestFor(env, owner);
        if (commands) commands->stop = true;
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", error.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_torsher_androidtv_VrSession_configure(JNIEnv* env, jobject owner, jfloat aspect, jfloat scale,
                                              jboolean recenter, jboolean videoVisible,
                                              jint projection, jint stereo, jboolean full, jboolean swap,
                                              jint width, jint height, jboolean browsing, jint orientation,
                                              jboolean surfaceFlip) {
    try {
        const auto commands = requestFor(env, owner);
        if (!commands) return;
        std::scoped_lock lock(commands->mutex);
        auto& settings = commands->settings;
        if (std::isfinite(aspect) && aspect > 0) settings.aspect = std::clamp(aspect, 0.1f, 10.0f);
        if (std::isfinite(scale) && scale > 0) settings.scale = std::clamp(scale, kMinScale, kMaxScale);
        settings.recenter = settings.recenter || recenter == JNI_TRUE;
        settings.videoVisible = videoVisible == JNI_TRUE;
        settings.browsing = browsing == JNI_TRUE;
        settings.surfaceFlip = surfaceFlip == JNI_TRUE;
        settings.projection = static_cast<Projection>(
            std::clamp<int>(projection, 0, static_cast<int>(Projection::Fit)));
        settings.orientation = static_cast<Orientation>(
            std::clamp<int>(orientation, 0, static_cast<int>(Orientation::Rotate180)));
        settings.stereo = std::clamp<int>(stereo, 0, 2);
        settings.full = full == JNI_TRUE;
        settings.swap = swap == JNI_TRUE;
        // The Android producer sets the buffer dimensions and may change them on HLS switches.
        settings.decodedSize = {width > 1 ? width : kWidth, height > 1 ? height : kHeight};
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", error.what());
    }
}
