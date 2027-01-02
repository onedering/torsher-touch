#include "../app/src/vr/cpp/geometry.h"

#include <array>
#include <cassert>
#include <cmath>
#include <limits>

namespace {

void expectCrop(touchvr::ImageSize image, int stereo, bool swap, int eye,
                touchvr::Crop expected, bool flipY = false) {
    const auto actual = touchvr::crop(image, stereo, swap, eye, flipY);
    assert(actual.x == expected.x);
    assert(actual.y == expected.y);
    assert(actual.width == expected.width);
    assert(actual.height == expected.height);
}

void testCrop() {
    constexpr touchvr::ImageSize even{1920, 1080};
    constexpr touchvr::ImageSize odd{1921, 1081};
    expectCrop(even, 0, false, 0, {0, 0, 1920, 1080});
    expectCrop(even, 0, true, 1, {0, 0, 1920, 1080});
    expectCrop(even, 1, false, 1, {960, 0, 960, 1080});
    expectCrop(even, 2, false, 1, {0, 540, 1920, 540});
    expectCrop(odd, 1, false, 0, {0, 0, 960, 1081});
    expectCrop(odd, 1, false, 1, {960, 0, 961, 1081});
    expectCrop(odd, 1, true, 0, {960, 0, 961, 1081});
    expectCrop(odd, 1, true, 1, {0, 0, 960, 1081});
    expectCrop(odd, 2, false, 0, {0, 0, 1921, 540});
    expectCrop(odd, 2, false, 1, {0, 540, 1921, 541});
    expectCrop(odd, 2, true, 0, {0, 540, 1921, 541});
    expectCrop(odd, 2, true, 1, {0, 0, 1921, 540});
    assert(touchvr::questSurfaceFlip("Oculus", "Mobile"));
    assert(touchvr::questSurfaceFlip("Meta", "Meta Quest 3S"));
    assert(!touchvr::questSurfaceFlip("Other", "Test HMD"));
    expectCrop(odd, 2, false, 0, {0, 541, 1921, 540}, true);
    expectCrop(odd, 2, false, 1, {0, 0, 1921, 541}, true);
    expectCrop(odd, 2, true, 0, {0, 0, 1921, 541}, true);
    expectCrop(odd, 1, false, 0, {0, 0, 960, 1081}, true);
    expectCrop(odd, 1, false, 1, {960, 0, 961, 1081}, true);
    expectCrop(even, 0, false, 0, {0, 0, 1920, 1080}, true);
}

void testSwapchainCrop() {
    // A Full SBS decoder frame and its Android Surface swapchain can have different extents.
    constexpr touchvr::ImageSize fullSbs{3840, 1080};
    const auto image = touchvr::imageSize(fullSbs, 1920, 1080);
    expectCrop(image, 0, false, 0, {0, 0, 1920, 1080});
    expectCrop(image, 1, false, 0, {0, 0, 960, 1080});
    expectCrop(image, 1, false, 1, {960, 0, 960, 1080});
    expectCrop(image, 1, true, 0, {960, 0, 960, 1080});
    expectCrop(image, 1, true, 1, {0, 0, 960, 1080});

    const auto resized = touchvr::imageSize(fullSbs, 2560, 720);
    expectCrop(resized, 1, false, 0, {0, 0, 1280, 720});
    expectCrop(resized, 1, false, 1, {1280, 0, 1280, 720});

    const auto overUnder = touchvr::imageSize({1920, 2160}, 1920, 1080);
    expectCrop(overUnder, 2, false, 0, {0, 0, 1920, 540});
    expectCrop(overUnder, 2, false, 1, {0, 540, 1920, 540});

    const auto unavailable = touchvr::imageSize(fullSbs, 1920, 0);
    expectCrop(unavailable, 1, false, 1, {1920, 0, 1920, 1080});
    const auto invalid = touchvr::imageSize(fullSbs, std::numeric_limits<uint32_t>::max(), 1080);
    expectCrop(invalid, 1, false, 1, {1920, 0, 1920, 1080});
}

void testEyeAspect() {
    constexpr float aspect = 16.0f / 9.0f;
    assert(touchvr::eyeAspect(aspect, 0, false) == aspect);
    assert(touchvr::eyeAspect(aspect, 0, true) == aspect);
    assert(touchvr::eyeAspect(aspect, 1, false) == aspect);
    assert(touchvr::eyeAspect(aspect, 2, false) == aspect);
    assert(touchvr::eyeAspect(2 * aspect, 1, true) == aspect);
    assert(touchvr::eyeAspect(aspect / 2, 2, true) == aspect);
}

void expectSize(touchvr::ScreenSize actual, float width, float height) {
    assert(std::abs(actual.width - width) < 1e-5f);
    assert(std::abs(actual.height - height) < 1e-5f);
}

void testViewSize() {
    using touchvr::Framing;
    // The outer edges determine Fill and the edges shared by both eyes determine Fit.
    constexpr std::array<touchvr::PlanePoint, 4> left{{
        {-2.8f, -2.0f}, {1.6f, -2.0f}, {1.6f, 2.1f}, {-2.8f, 2.1f},
    }};
    constexpr std::array<touchvr::PlanePoint, 4> right{{
        {-1.7f, -1.8f}, {2.7f, -1.8f}, {2.7f, 1.9f}, {-1.7f, 1.9f},
    }};
    constexpr touchvr::ViewOutlines eyes{left, right};
    expectSize(touchvr::viewSize(eyes, touchvr::eyeAspect(4, 1, true), Framing::Fill), 8.4f, 4.2f);
    expectSize(touchvr::viewSize(eyes, touchvr::eyeAspect(4, 1, true), Framing::Fit), 3.2f, 1.6f);
    expectSize(touchvr::viewSize(eyes, 0.5f, Framing::Fill), 5.6f, 11.2f);
    expectSize(touchvr::viewSize(eyes, 0.5f, Framing::Fit), 1.8f, 3.6f);

    // A tilted view can clip the video corners even when its bounding box contains them.
    constexpr std::array<touchvr::PlanePoint, 4> tilted{{{0, -2}, {2, 0}, {0, 2}, {-2, 0}}};
    constexpr touchvr::ViewOutlines tiltedEyes{tilted, tilted};
    expectSize(touchvr::viewSize(tiltedEyes, 2, Framing::Fill), 8, 4);
    expectSize(touchvr::viewSize(tiltedEyes, 2, Framing::Fit), 8.0f / 3, 4.0f / 3);
    expectSize(touchvr::viewSize({}, 2, Framing::Fit), 0, 0);
    expectSize(touchvr::viewSize(eyes, 0, Framing::Fill), 0, 0);
}

void testCurve() {
    constexpr float width = 3.2f;
    constexpr float height = 1.8f;
    constexpr float radius = 2.5f;
    float u = -1;
    float v = -1;

    const auto aim = [&](float horizontal, float vertical) {
        const float angle = (horizontal - 0.5f) * width / radius;
        return touchvr::intersectCurve(0, 0, radius, std::sin(angle) * radius,
                                       (0.5f - vertical) * height, -std::cos(angle) * radius,
                                       width, height, radius, u, v);
    };
    const auto expectHit = [&](float horizontal, float vertical) {
        assert(aim(horizontal, vertical));
        assert(std::abs(u - horizontal) < 1e-6f);
        assert(std::abs(v - vertical) < 1e-6f);
    };
    expectHit(0.5f, 0.5f);
    expectHit(0.25f, 0.75f);
    expectHit(0.0f, 0.0f);
    expectHit(1.0f, 0.0f);
    expectHit(0.0f, 1.0f);
    expectHit(1.0f, 1.0f);

    const float previousU = u;
    const float previousV = v;
    assert(!aim(-0.02f, 0.5f));
    assert(!aim(1.02f, 0.5f));
    assert(!aim(0.5f, -0.02f));
    assert(!aim(0.5f, 1.02f));
    assert(!touchvr::intersectCurve(0, 0, radius, 0, 0, 1, width, height, radius, u, v));
    assert(!touchvr::intersectCurve(0, 0, radius, 0, 1, 0, width, height, radius, u, v));
    assert(!touchvr::intersectCurve(3, 0, radius, 0, 0, -1, width, height, radius, u, v));
    assert(!touchvr::intersectCurve(0, 0, radius, 0, 0, -1, width, 0, radius, u, v));
    assert(u == previousU && v == previousV);

    // The nearer cylinder hit is outside the visible arc, but the farther hit is visible.
    assert(touchvr::intersectCurve(0, 0, 6, 0, 0, -2, width, height, radius, u, v));
    assert(u == 0.5f && v == 0.5f);

    // Aim from an offset controller to a known point, independently of the cylinder center.
    constexpr float angle = 0.25f * width / radius;
    const float screenX = std::sin(angle) * radius;
    const float screenZ = (1 - std::cos(angle)) * radius;
    assert(touchvr::intersectCurve(-0.2f, -0.3f, 1.5f, screenX + 0.2f, 0.3f,
                                   screenZ - 1.5f, width, height, radius, u, v));
    assert(std::abs(u - 0.75f) < 1e-6f);
    assert(std::abs(v - 0.5f) < 1e-6f);
}

}  // namespace

int main() {
    testCrop();
    testSwapchainCrop();
    testEyeAspect();
    testViewSize();
    testCurve();
}
