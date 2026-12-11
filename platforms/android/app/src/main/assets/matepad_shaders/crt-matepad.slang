#version 450
// SPDX-License-Identifier: GPL-3.0+
// MatePad fork: a light CRT look (scanlines, aperture-grille mask, gentle curvature, vignette).
// One pass, cheap enough for a tablet GPU at the chain's reduced scale.

layout(push_constant) uniform Push
{
    vec4 SourceSize;
    vec4 OutputSize;
    uint FrameCount;
    float SCANLINE_STRENGTH;
    float MASK_STRENGTH;
    float CURVATURE;
    float VIGNETTE;
} params;

#pragma parameter SCANLINE_STRENGTH "Scanline strength" 0.40 0.0 1.0 0.05
#pragma parameter MASK_STRENGTH "Mask strength" 0.15 0.0 0.5 0.05
#pragma parameter CURVATURE "Screen curvature" 0.04 0.0 0.15 0.01
#pragma parameter VIGNETTE "Vignette" 0.25 0.0 1.0 0.05

layout(std140, set = 0, binding = 0) uniform UBO
{
    mat4 MVP;
} global;

#pragma stage vertex
layout(location = 0) in vec4 Position;
layout(location = 1) in vec2 TexCoord;
layout(location = 0) out vec2 vTexCoord;

void main()
{
    gl_Position = global.MVP * Position;
    vTexCoord = TexCoord;
}

#pragma stage fragment
layout(location = 0) in vec2 vTexCoord;
layout(location = 0) out vec4 FragColor;
layout(set = 0, binding = 2) uniform sampler2D Source;

void main()
{
    // Barrel curvature around the centre.
    vec2 c = vTexCoord * 2.0 - 1.0;
    c *= 1.0 + params.CURVATURE * dot(c, c);
    vec2 uv = c * 0.5 + 0.5;
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
        FragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }

    vec3 col = texture(Source, uv).rgb;

    // Scanlines follow the source's lines, so they line up with the game's own pixels.
    float line = uv.y * params.SourceSize.y;
    float beam = 0.5 + 0.5 * cos(6.28318530718 * line);
    col *= mix(1.0, 0.55 + 0.45 * beam, params.SCANLINE_STRENGTH);

    // Aperture-grille mask on output pixels: R, G, B stripes.
    float stripe = mod(floor(vTexCoord.x * params.OutputSize.x), 3.0);
    vec3 mask = vec3(stripe == 0.0 ? 1.0 : 1.0 - params.MASK_STRENGTH,
                     stripe == 1.0 ? 1.0 : 1.0 - params.MASK_STRENGTH,
                     stripe == 2.0 ? 1.0 : 1.0 - params.MASK_STRENGTH);
    col *= mask;

    // Give back the light the scanlines and mask took away.
    col *= 1.0 + 0.45 * params.SCANLINE_STRENGTH + 0.6 * params.MASK_STRENGTH;

    // Darker corners, like a tube.
    float v = 1.0 - params.VIGNETTE * 0.5 * dot(c * 0.7, c * 0.7);
    col *= clamp(v, 0.0, 1.0);

    FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
