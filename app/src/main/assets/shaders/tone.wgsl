// The chroma residual RGB - Y*1 is in the plane orthogonal to l.
// Filtering both coordinates with identical weights commutes with rotation.
const luma=vec3f(0.288040238,0.711874097,0.000085665);
fn roll(v:f32,h:f32)->f32{return v*v/(max(h,0.25)+v);}
