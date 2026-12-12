uniform float uniform_slot_0;
uniform float uniform_slot_1;
uniform float uniform_slot_2;
uniform float uniform_slot_3;
uniform float zenith_fxaa_enabled;

float FxaaLuma(vec3 color) {
    return dot(color, vec3(0.299, 0.587, 0.114));
}

vec3 ZenithFxaa(vec2 uv) {
    vec2 pixel = GetInvResolution();
    vec3 nw = texture(color_texture, uv + pixel * vec2(-1.0, -1.0)).rgb;
    vec3 ne = texture(color_texture, uv + pixel * vec2(1.0, -1.0)).rgb;
    vec3 sw = texture(color_texture, uv + pixel * vec2(-1.0, 1.0)).rgb;
    vec3 se = texture(color_texture, uv + pixel * vec2(1.0, 1.0)).rgb;
    vec3 center = texture(color_texture, uv).rgb;
    float luma_min = min(FxaaLuma(center),
        min(min(FxaaLuma(nw), FxaaLuma(ne)), min(FxaaLuma(sw), FxaaLuma(se))));
    float luma_max = max(FxaaLuma(center),
        max(max(FxaaLuma(nw), FxaaLuma(ne)), max(FxaaLuma(sw), FxaaLuma(se))));
    float luma_range = luma_max - luma_min;
    if (luma_range < max(0.0312, luma_max * 0.125)) {
        return center;
    }

    float direction_x = -((FxaaLuma(nw) + FxaaLuma(ne)) -
                          (FxaaLuma(sw) + FxaaLuma(se)));
    float direction_y = (FxaaLuma(nw) + FxaaLuma(sw)) -
                        (FxaaLuma(ne) + FxaaLuma(se));
    float direction_reduce = max((FxaaLuma(nw) + FxaaLuma(ne) +
                                  FxaaLuma(sw) + FxaaLuma(se)) * 0.03125, 0.0078125);
    float inverse_min = 1.0 / (min(abs(direction_x), abs(direction_y)) + direction_reduce);
    vec2 direction = clamp(vec2(direction_x, direction_y) * inverse_min,
                            vec2(-8.0), vec2(8.0)) * pixel;
    vec3 sample_a = 0.5 * (
        texture(color_texture, uv + direction * (1.0 / 3.0 - 0.5)).rgb +
        texture(color_texture, uv + direction * (2.0 / 3.0 - 0.5)).rgb);
    vec3 sample_b = sample_a * 0.5 + 0.25 * (
        texture(color_texture, uv + direction * -0.5).rgb +
        texture(color_texture, uv + direction * 0.5).rgb);
    float luma_b = FxaaLuma(sample_b);
    return (luma_b < luma_min || luma_b > luma_max) ? sample_a : sample_b;
}

float3 ACES(float3 color) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((color * (a * color + b)) /
                 (color * (c * color + d) + e),
                 0.0, 1.0);
}

void main() {
    highp vec2 uv = GetCoordinates();
    mediump vec3 color = texture(color_texture, uv).rgb;
    if (zenith_fxaa_enabled > 0.5) {
        color = ZenithFxaa(uv);
    }

    mediump vec3 rgbNW = texture(color_texture, uv + GetInvResolution() * vec2(-1.0, -1.0)).rgb;
    mediump vec3 rgbN = texture(color_texture, uv + GetInvResolution() * vec2(0.0, -1.0)).rgb;
    mediump vec3 rgbNE = texture(color_texture, uv + GetInvResolution() * vec2(1.0, -1.0)).rgb;
    mediump vec3 rgbW = texture(color_texture, uv + GetInvResolution() * vec2(-1.0, 0.0)).rgb;
    mediump vec3 rgbE = texture(color_texture, uv + GetInvResolution() * vec2(1.0, 0.0)).rgb;
    mediump vec3 rgbSW = texture(color_texture, uv + GetInvResolution() * vec2(-1.0, 1.0)).rgb;
    mediump vec3 rgbS = texture(color_texture, uv + GetInvResolution() * vec2(0.0, 1.0)).rgb;
    mediump vec3 rgbSE = texture(color_texture, uv + GetInvResolution() * vec2(1.0, 1.0)).rgb;

    mediump vec3 average =
        (rgbNW + rgbN + rgbNE + rgbW + color + rgbE + rgbSW + rgbS + rgbSE) * 0.111111;
    mediump vec3 minimum = min(color, min(rgbNW, min(rgbN, min(rgbNE,
        min(rgbW, min(rgbE, min(rgbSW, min(rgbS, rgbSE)))))));
    mediump vec3 maximum = max(color, max(rgbNW, max(rgbN, max(rgbNE,
        max(rgbW, max(rgbE, max(rgbSW, max(rgbS, rgbSE)))))));
    mediump vec3 contrast = maximum - minimum;
    mediump vec3 detailMask = clamp(contrast / (maximum + 0.0625), 0.0, 1.0);

    float sharpness = clamp(uniform_slot_3, 0.0, 1.0);
    mediump vec3 sharpened =
        clamp(color + (color - average) * detailMask * sharpness * 1.5, 0.0, 1.0);

    mediump vec3 exposed = sharpened * max(uniform_slot_0, 0.0);
    mediump vec3 aces = ACES(exposed);
    mediump float luminance = dot(aces, vec3(0.2126, 0.7152, 0.0722));
    mediump vec3 saturated = mix(vec3(luminance), aces, max(uniform_slot_1, 0.0));

    highp vec2 vignetteUV = abs(uv * 2.0 - 1.0);
    highp float vignetteDistance = max(vignetteUV.x, vignetteUV.y);
    mediump float vignette =
        1.0 - clamp(uniform_slot_2, 0.0, 1.0) *
                  smoothstep(0.55, 1.0, vignetteDistance);
    saturated *= vignette;

    int bx = int(mod(gl_FragCoord.x, 4.0));
    int by = int(mod(gl_FragCoord.y, 4.0));
    mediump float bayer = 0.0;
    if (by == 0) {
        bayer = bx == 0 ? 0.0 : bx == 1 ? 8.0 : bx == 2 ? 2.0 : 10.0;
    } else if (by == 1) {
        bayer = bx == 0 ? 12.0 : bx == 1 ? 4.0 : bx == 2 ? 14.0 : 6.0;
    } else if (by == 2) {
        bayer = bx == 0 ? 3.0 : bx == 1 ? 11.0 : bx == 2 ? 1.0 : 9.0;
    } else {
        bayer = bx == 0 ? 15.0 : bx == 1 ? 7.0 : bx == 2 ? 13.0 : 5.0;
    }
    float dither = (bayer / 16.0 - 0.5) / 255.0;
    SetOutput(float4(clamp(saturated + dither, 0.0, 1.0), 1.0));
}
