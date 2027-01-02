#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <string_view>

namespace touchvr {

struct Crop {
    int x, y, width, height;
};

struct ImageSize {
    int width, height;
};

inline ImageSize imageSize(ImageSize decoded, uint32_t reportedWidth, uint32_t reportedHeight) {
    constexpr auto maxExtent = static_cast<uint32_t>(std::numeric_limits<int>::max());
    if (reportedWidth <= 1 || reportedHeight <= 1 ||
        reportedWidth > maxExtent || reportedHeight > maxExtent) return decoded;
    return {static_cast<int>(reportedWidth), static_cast<int>(reportedHeight)};
}

inline bool questSurfaceFlip(std::string_view runtime, std::string_view system) {
    return runtime.find("Oculus") == 0 || runtime.find("Meta Quest") == 0 ||
           system.find("Quest") != std::string_view::npos;
}

// Stereo order is left/right for side-by-side and top/bottom for over-under.
inline Crop crop(ImageSize image, int stereo, bool swap, int eye, bool flipY = false) {
    const auto [width, height] = image;
    const bool second = (eye == 1) != swap;
    if (stereo == 1) {
        const int half = width / 2;
        return second ? Crop{half, 0, width - half, height} : Crop{0, 0, half, height};
    }
    if (stereo == 2) {
        const int half = height / 2;
        auto rect = second ? Crop{0, half, width, height - half} : Crop{0, 0, width, half};
        // Rebase the same packed rows when the compositor changes the vertical origin.
        if (flipY) rect.y = height - rect.y - rect.height;
        return rect;
    }
    return {0, 0, width, height};
}

inline float eyeAspect(float packedAspect, int stereo, bool full) {
    if (!full) return packedAspect;
    if (stereo == 1) return packedAspect / 2;
    if (stereo == 2) return packedAspect * 2;
    return packedAspect;
}

struct PlanePoint {
    float x, y;
};

// Counterclockwise corners of each eye's view projected onto the screen plane.
using ViewOutlines = std::array<std::array<PlanePoint, 4>, 2>;

struct ScreenSize {
    float width, height;
};

enum class Framing { Fill, Fit };

inline ScreenSize viewSize(const ViewOutlines& eyes, float aspect, Framing framing) {
    if (!(aspect > 0 && std::isfinite(aspect))) return {};

    const bool fill = framing == Framing::Fill;
    float halfHeight = fill ? 0 : std::numeric_limits<float>::max();
    for (const auto& eye : eyes) {
        for (std::size_t i = 0; i < eye.size(); ++i) {
            const auto corner = eye[i];
            if (fill) {
                // Include every eye's corners in the same centered rectangle.
                halfHeight = std::max({halfHeight, std::abs(corner.x) / aspect, std::abs(corner.y)});
            } else {
                // Keep all four rectangle corners inside each edge's inward half-plane.
                const auto next = eye[(i + 1) % eye.size()];
                const float dx = next.x - corner.x;
                const float dy = next.y - corner.y;
                const float margin = dy * corner.x - dx * corner.y;
                const float extent = std::abs(dy) * aspect + std::abs(dx);
                if (!(margin > 0 && extent > 0)) return {};
                halfHeight = std::min(halfHeight, margin / extent);
            }
        }
    }
    return {2 * halfHeight * aspect, 2 * halfHeight};
}

// The cylinder is tangent at the screen center, with axis parallel to +Y.
// Its centerline is z = radius and width is measured along the arc.
inline bool intersectCurve(float ox, float oy, float oz, float dx, float dy, float dz,
                           float width, float height, float radius, float& u, float& v) {
    if (!(width > 0 && height > 0 && radius > 0)) return false;

    const double x = ox;
    const double z = static_cast<double>(oz) - radius;
    const double vx = dx;
    const double vz = dz;
    const double a = vx * vx + vz * vz;
    const double b = x * vx + z * vz;
    const double c = x * x + z * z - static_cast<double>(radius) * radius;
    const double discriminant = b * b - a * c;
    if (!(a > 0 && discriminant >= 0)) return false;

    const double root = std::sqrt(discriminant);
    const double near = (-b - root) / a;
    const double far = (-b + root) / a;
    const auto hit = [&](double distance) {
        if (!(distance > 0)) return false;
        const double hitX = x + vx * distance;
        const double hitY = oy + dy * distance;
        const double hitZ = z + vz * distance;
        const double arc = radius * std::atan2(hitX, -hitZ);
        const double horizontal = 0.5 + arc / width;
        const double vertical = 0.5 - hitY / height;
        // Vertices sent to the renderer use float coordinates.
        constexpr double tolerance = 1e-6;
        if (!(horizontal >= -tolerance && horizontal <= 1 + tolerance &&
              vertical >= -tolerance && vertical <= 1 + tolerance)) return false;
        u = static_cast<float>(std::clamp(horizontal, 0.0, 1.0));
        v = static_cast<float>(std::clamp(vertical, 0.0, 1.0));
        return true;
    };
    return hit(near) || hit(far);
}

}  // namespace touchvr
