#version 450
layout(local_size_x = 64) in;
layout(std430, binding = 0) readonly buffer InS { double s[]; };
layout(std430, binding = 1) readonly buffer InC { double c[]; };
layout(std430, binding = 2) readonly buffer InR { double r[]; };
layout(std430, binding = 3) readonly buffer InMinMax { ivec2 minmax[]; };
layout(std430, binding = 4) writeonly buffer OutRuns { ivec2 runs[]; };
void main() {
    uint i = gl_GlobalInvocationID.x;
    if (i >= uint(s.length())) {
        return;
    }
    double sv = s[i];
    double cv = c[i];
    double rv = r[i];
    int mn = minmax[i].x;
    int mx = minmax[i].y;
    int lo = mx + 1;
    int hi = mx;
    for (int k = mn; k <= mx; k++) {
        double d = ((double(k) + 0.5) - cv) / rv;
        if (sv + d * d < 1.0) {
            if (k < lo) {
                lo = k;
            }
            hi = k;
        }
    }
    runs[i] = ivec2(lo, hi);
}
