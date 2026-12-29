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
