// The chroma residual RGB - Y*1 is in the plane orthogonal to l.
// Filtering both coordinates with identical weights commutes with rotation.
const luma=vec3f(0.288040238,0.711874097,0.000085665);
var<workgroup> working:array<f32,1024>;
var<workgroup> lines:array<vec2f,768>;

fn restore(i:u32,k:u32)->vec3f{
 let src=working[i];
 let variance=max(1e-8,p[32]*max(src,0)+p[33]);
 var sum=vec2f(0);
 var norm=0.0;
 for(var y=-2;y<=2;y++){
  for(var x=-2;x<=2;x++){
   let other=working[u32(i32(i)+32*y+x)];
   let dy=other-src;
   let weight=exp(-f32(x*x+y*y)/4.5-dy*dy/(128*variance));
   sum+=weight*lines[u32(i32(k)+20*y+x)];
   norm+=weight;
  }
 }
 let rb=mix(lines[k],sum/norm,min(0.85,8*sqrt(variance)));
 return vec3f(rb.x,-dot(rb,luma.rb)/luma.g,rb.y)+src;
}

fn guided(lane:u32,r:i32,skip:bool){
 // Horizontal and vertical moments, then the same two passes on (a,b).
 for(var j=lane;j<select(768u,0u,skip);j+=256u){
  let i=i32(j/24u)*32+4+i32(j%24u);
  var s=vec2f(0);
  for(var x=-r;x<=r;x++){
   let v=log2(max(working[u32(i+x)],1e-4));
   s+=vec2f(v,v*v);
  }
  lines[j]=s/f32(2*r+1);
 }
 workgroupBarrier();
 for(var j=lane;j<select(576u,0u,skip);j+=256u){
  var s=vec2f(0);
  for(var y=-r;y<=r;y++){s+=lines[u32(i32(j)+96+y*24)];}
  s/=f32(2*r+1);
  let v=max(s.y-s.x*s.x,0);
  let a=v/(v+0.01);
  tile[2u*j]=a;
  tile[2u*j+1u]=(1-a)*s.x;
 }
 workgroupBarrier();
 for(var j=lane;j<select(384u,0u,skip);j+=256u){
  let i=i32(j/16u)*24+4+i32(j%16u);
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
fn spatial(lane:u32,i:u32,r:i32,restored:vec3f)->vec3f{
 var ab=vec2f(0);
 for(var y=-r;y<=r;y++){ab+=lines[u32(i32(lane)+64+y*16)];}
 ab/=f32(2*r+1);
 let v=log2(max(working[i],1e-4));
 let q=ab.x*v+ab.y;
 let delta=0.25*roll(max(p[35]-q,0),p[35]-p[34])-0.5*roll(max(q-p[35],0),p[36]-p[35])+0.15*(v-q);
 return restored*exp2(delta);
}
