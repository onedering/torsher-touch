#include "../app/src/vr/cpp/geometry.h"

#include <cassert>
#include <cmath>

namespace {

void expectCrop(int width, int height, int stereo, bool swap, int eye,
                touchvr::Crop expected) {
    const auto actual = touchvr::crop(width, height, stereo, swap, eye);
    assert(actual.x == expected.x);
    assert(actual.y == expected.y);
    assert(actual.width == expected.width);
    assert(actual.height == expected.height);
}

void testCrop() {
    expectCrop(1920, 1080, 0, false, 0, {0, 0, 1920, 1080});
    expectCrop(1920, 1080, 0, true, 1, {0, 0, 1920, 1080});
    expectCrop(1920, 1080, 1, false, 1, {960, 0, 960, 1080});
    expectCrop(1920, 1080, 2, false, 1, {0, 540, 1920, 540});
    expectCrop(1921, 1081, 1, false, 0, {0, 0, 960, 1081});
    expectCrop(1921, 1081, 1, false, 1, {960, 0, 961, 1081});
    expectCrop(1921, 1081, 1, true, 0, {960, 0, 961, 1081});
    expectCrop(1921, 1081, 1, true, 1, {0, 0, 960, 1081});
    expectCrop(1921, 1081, 2, false, 0, {0, 0, 1921, 540});
    expectCrop(1921, 1081, 2, false, 1, {0, 540, 1921, 541});
    expectCrop(1921, 1081, 2, true, 0, {0, 540, 1921, 541});
    expectCrop(1921, 1081, 2, true, 1, {0, 0, 1921, 540});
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
    testEyeAspect();
    testCurve();
}
