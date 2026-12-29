// The chroma residual RGB - Y*1 is in the plane orthogonal to l.
// Filtering both coordinates with identical weights commutes with rotation.
const luma=vec3f(0.288040238,0.711874097,0.000085665);
var<workgroup> working:array<vec4f,576>;
var<workgroup> lines:array<vec2f,384>;

fn restore(i:u32)->vec3f{
 let src=working[i];
 let variance=max(1e-8,p[32]*max(src.w,0)+p[33]);
 var sum=vec3f(0);
 var norm=0.0;
 for(var y=-2;y<=2;y++){
  for(var x=-2;x<=2;x++){
   let other=working[u32(i32(i)+24*y+x)];
   let dy=other.w-src.w;
   let weight=exp(-f32(x*x+y*y)/4.5-dy*dy/(128*variance));
   sum+=weight*(other.rgb-other.w);
   norm+=weight;
  }
 }
 return src.rgb+min(0.85,8*sqrt(variance))*(sum/norm-(src.rgb-src.w));
}

fn guided(lane:u32,r:i32,skip:bool){
 // Horizontal and vertical moments, then the same two passes on (a,b).
 for(var j=lane;j<select(384u,0u,skip);j+=64u){
  let i=i32(j/16u)*24+4+i32(j%16u);
  var s=vec2f(0);
  for(var x=-r;x<=r;x++){
   let v=log2(max(working[u32(i+x)].w,1e-4));
   s+=vec2f(v,v*v);
  }
  lines[j]=s/f32(2*r+1);
 }
 workgroupBarrier();
 for(var j=lane;j<select(256u,0u,skip);j+=64u){
  var s=vec2f(0);
  for(var y=-r;y<=r;y++){s+=lines[u32(i32(j)+64+y*16)];}
  s/=f32(2*r+1);
  let v=max(s.y-s.x*s.x,0);
  let a=v/(v+0.01);
  tile[2u*j]=a;
  tile[2u*j+1u]=(1-a)*s.x;
 }
 workgroupBarrier();
 for(var j=lane;j<select(128u,0u,skip);j+=64u){
  let i=i32(j/8u)*16+4+i32(j%8u);
  var s=vec2f(0);
  for(var x=-r;x<=r;x++){
   let k=u32(2*(i+x));
   s+=vec2f(tile[k],tile[k+1u]);
  }
  lines[j]=s/f32(2*r+1);
 }
 workgroupBarrier();
}
fn roll(v:f32,h:f32)->f32{return v*v/(max(h,0.25)+v);}
fn spatial(lane:u32,i:u32,r:i32)->vec3f{
 var ab=vec2f(0);
 for(var y=-r;y<=r;y++){ab+=lines[u32(i32(lane)+32+y*8)];}
 ab/=f32(2*r+1);
 let v=log2(max(working[i].w,1e-4));
 let q=ab.x*v+ab.y;
 let delta=0.25*roll(max(p[35]-q,0),p[35]-p[34])-0.5*roll(max(q-p[35],0),p[36]-p[35])+0.15*(v-q);
 return restore(i)*exp2(delta);
}
