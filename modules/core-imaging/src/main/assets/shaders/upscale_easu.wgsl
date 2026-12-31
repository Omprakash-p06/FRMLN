@group(0) @binding(0) var<storage, read> src: array<u32>;
@group(0) @binding(1) var<storage, read> cfg: array<u32>;
@group(0) @binding(2) var<storage, read_write> dst: array<vec4f>;

fn fetch(p: vec2i) -> vec3f {
    let q = clamp(p, vec2i(0), vec2i(i32(cfg[0])-1,i32(cfg[1])-1));
    let v = unpack4x8unorm(src[u32(q.y-i32(cfg[4]))*cfg[0]+u32(q.x)]).xyz;
    return sqrt(select(v/12.92,pow((v+0.055)/1.055,vec3f(2.4)),v>vec3f(0.04045)));
}
fn luma(p:vec2i)->f32 {return dot(fetch(p),vec3f(0.25,0.5,0.25));}
@compute @workgroup_size(8,8)
fn main(@builtin(global_invocation_id) id:vec3u) {
    if(id.x>=cfg[2] || id.y>=cfg[6]+2u){return;}
    let yy=clamp(i32(id.y+cfg[5])-1,0,i32(cfg[3])-1);
    let pos=(vec2f(f32(id.x),f32(yy))+0.5)*vec2f(f32(cfg[0])/f32(cfg[2]),f32(cfg[1])/f32(cfg[3]))-0.5;
    let base=vec2i(floor(pos));
    let f=fract(pos);
    var grad=vec2f(0);
    var strength=0.0;
    var bilinear=vec3f(0);
    var lo=vec3f(1);
    var hi=vec3f(0);
    for(var i=0;i<4;i++){
        let offset=vec2i(i%2,i/2);
        let q=base+offset;
        let t=1.0-abs(f-vec2f(offset));
        let weight=t.x*t.y;
        let g=vec2f(luma(q+vec2i(1,0))-luma(q-vec2i(1,0)),luma(q+vec2i(0,1))-luma(q-vec2i(0,1)));
        grad+=weight*g;
        strength+=weight*length(g);
        bilinear+=weight*fetch(q);
        lo=min(lo,fetch(q)); hi=max(hi,fetch(q));
    }
    let axis=select(vec2f(1,0),grad/max(length(grad),0.00001),length(grad)>0.00001);
    let edge=clamp(length(grad)/(strength+0.05),0.0,1.0);
    let lobe=0.5-0.21*edge;
    var sum=vec3f(0);
    var total=0.0;
    for(var y=-1;y<=2;y++){for(var x=-1;x<=2;x++){
        if((x==-1||x==2)&&(y==-1||y==2)){continue;}
        let v=vec2f(f32(x),f32(y))-f;
        let uv=vec2f(dot(axis,v)*(1.0+0.4*edge),dot(vec2f(-axis.y,axis.x),v)*(1.0-0.32*edge));
        let d=min(dot(uv,uv),1.0/lobe);
        let a=0.4*d-1.0;
        let b=lobe*d-1.0;
        let weight=(1.5625*a*a-0.5625)*b*b;
        sum+=weight*fetch(base+vec2i(x,y)); total+=weight;
    }}
    let span=hi-lo;
    let contrast=smoothstep(0.025,0.075,max(span.r,max(span.g,span.b)));
    let v=clamp(mix(bilinear,sum/max(total,0.00001),contrast),lo,hi);
    dst[id.y*cfg[2]+id.x]=vec4f(v*v,1);
}
