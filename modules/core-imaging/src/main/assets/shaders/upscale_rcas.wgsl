@group(0) @binding(0) var<storage, read> src: array<vec4f>;
@group(0) @binding(1) var<storage, read> cfg: array<u32>;
@group(0) @binding(2) var<storage, read_write> dst: array<u32>;
@group(0) @binding(3) var<storage, read> original: array<u32>;

fn sampleOriginal(p: vec2i) -> vec3f {
    let q = clamp(p, vec2i(0), vec2i(i32(cfg[0]) - 1, i32(cfg[1]) - 1));
    return unpack4x8unorm(original[(u32(q.y) - cfg[4]) * cfg[0] + u32(q.x)]).xyz;
}

@compute @workgroup_size(8, 8)
fn main(@builtin(global_invocation_id) id: vec3u) {
    let width = cfg[2];
    if (id.x >= width || id.y >= cfg[6]) { return; }
    let i = (id.y + 1u) * width + id.x;
    let c = src[i].xyz;
    let n = src[i - width].xyz;
    let s = src[i + width].xyz;
    let e = src[select(i + 1u, i, id.x + 1u == width)].xyz;
    let w = src[select(i - 1u, i, id.x == 0u)].xyz;
    let low = min(min(n, s), min(e, w));
    let high = max(max(n, s), max(e, w));
    let ring = n + s + e + w;
    let avg = ring * 0.25;
    let strength = bitcast<f32>(cfg[7]);
    let gate = smoothstep(0.003, 0.055, dot(high - low, vec3f(0.25, 0.5, 0.25)));
    let limit = min(c / max(ring, vec3f(0.00001)), (1.0 - c) / max(4.0 - ring, vec3f(0.00001)));
    let a = min(0.22, min(limit.x, min(limit.y, limit.z))) * strength * gate;
    let rcas = (c - a * ring) / max(1.0 - 4.0 * a, 0.12);
    let acutance = (c - avg) * (0.25 + 0.95 * strength) * gate;
    let v = clamp(rcas + acutance, vec3f(0.0), vec3f(1.0));
    let enc = select(12.92 * v, 1.055 * pow(v, vec3f(1.0 / 2.4)) - 0.055, v > vec3f(0.0031308));
    let xy = vec2f(f32(id.x), f32(id.y + cfg[5]));
    let p = vec2i(floor((xy + 0.5) * vec2f(f32(cfg[0]), f32(cfg[1])) / vec2f(f32(width), f32(cfg[3])) - 0.5));
    let tl = sampleOriginal(p);
    let tr = sampleOriginal(p + vec2i(1, 0));
    let bl = sampleOriginal(p + vec2i(0, 1));
    let br = sampleOriginal(p + vec2i(1, 1));
    let origMin = min(min(tl, tr), min(bl, br));
    let origMax = max(max(tl, tr), max(bl, br));
    let overshoot = (origMax - origMin) * (0.14 * strength * gate);
    let bounded = clamp(enc, max(vec3f(0.0), origMin - overshoot), min(vec3f(1.0), origMax + overshoot));
    dst[id.y * width + id.x] = pack4x8unorm(vec4f(bounded, 1.0));
}
