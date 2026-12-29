fn node(base:u32,i:u32)->vec3f{
 let a=base+6u+3u*i;
 return vec3f(p[a],p[a+1u],p[a+2u]);
}
fn userGrade(c:vec3f)->vec3f{
 if(p[31]==0){return c;}
 let base=u32(p[29]);
 let n=u32(p[30]);
 let lo=vec3f(p[base],p[base+1u],p[base+2u]);
 let hi=vec3f(p[base+3u],p[base+4u],p[base+5u]);
 let s=saturate((c-lo)/(hi-lo))*f32(n-1u);
 let i=min(vec3u(s),vec3u(n-2u));
 let f=s-vec3f(i);
 let a=i.x+n*(i.y+n*i.z);
 var u=vec2f(f.x,1);
 var v=vec2f(f.y,f32(n));
 var w=vec2f(f.z,f32(n*n));
 if(u.x<v.x){let t=u;u=v;v=t;}
 if(v.x<w.x){let t=v;v=w;w=t;}
 if(u.x<v.x){let t=u;u=v;v=t;}
 let result=node(base,a)*(1-u.x)+node(base,a+u32(u.y))*(u.x-v.x)
  +node(base,a+u32(u.y+v.y))*(v.x-w.x)+node(base,a+1u+n+n*n)*w.x;
 return saturate(mix(c,result,p[31]));
}
fn grade(working:vec3f)->vec3f {
 let rgb=vec3f(dot(working,vec3f(2.034075868,-0.727334153,-0.306741715)),
 dot(working,vec3f(-0.228813164,1.23173013,-0.002916965)),
 dot(working,vec3f(-0.008569786,-0.153286654,1.16185644)))*p[28];
 var y=dot(rgb,vec3f(0.2126729,0.7151522,0.0721749));
 var curve=vec2f(1.24,0.18);
 if(p[27]==2){y=dot(rgb,vec3f(0.34,0.56,0.10));curve=vec2f(1.48,0.16);}
 if(p[27]==1){curve=vec2f(1.12,0.215);}
 if(y<=0){return vec3f(0);}
 let diff=rgb-y;
 let m=abs(diff);
 let d=diff/max(y,max(m.x,max(m.y,m.z)));
 let tRaw=1/(1+(1-curve.y)/curve.y*pow(0.18/y,curve.x));
 var t=tRaw;
 var c=vec3f(t);
 if(p[27]==0){
  // NEUT: Honest neutral color with linear midtone chroma and smooth neutral white shoulder
  let shoulder=1.0-smoothstep(0.76,1.0,t);
  c=saturate(vec3f(t)+diff*(t/max(y,1e-4))*(0.98*shoulder));
 } else if(p[27]==1){
  // CHRM: Cool Filmic / Urban Negative — airy lifted shadows, cool cyan-slate cast, muted olive-teal greens, protected warm skin
  t=0.016+0.984*tRaw;
  let warm=saturate(2.6*(d.r-d.g))*saturate(3.2*(d.g-d.b));
  let green=saturate(2.2*(d.g-max(d.r,d.b)));
  let shoulder=1.0-smoothstep(0.72,1.0,t);
  let sat=(0.86+0.20*warm-0.28*green)*shoulder;
  let base=vec3f(t)+diff*(t/max(y,1e-4))*sat;
  let shadowMid=(1.0-smoothstep(0.58,0.96,t))*(1.0-0.75*warm);
  let coolCast=vec3f(-0.036,0.008,0.056)*shadowMid*(0.30+0.70*t);
  let tealFoliage=vec3f(-0.024,-0.010,0.038)*green*t*shoulder;
  let warmGlow=vec3f(0.022,0.006,-0.016)*warm*shadowMid*t;
  c=saturate(base+coolCast+tealFoliage+warmGlow);
 }
 return select(1.055*pow(c,vec3f(1/2.4))-0.055,12.92*c,c<=vec3f(0.0031308));
}
@compute @workgroup_size(8,8)
fn main(@builtin(global_invocation_id) id:vec3u,@builtin(local_invocation_id) local:vec3u) {
 // Sample one calibrated site per 16x16 square during the anchor pass.
 let lane=local.y*8u+local.x;
 let ox=i32(id.x-local.x);
 let oy=i32(id.y-local.y);
 let sampling=p[39]>0;
 let selected=(ox%16==0 && oy%16==0);
 let samples=select(784u,select(25u,0u,selected),sampling);
 for(var i=lane;i<samples;i+=64u){
  let slot=select(i,8u+i%5u+(8u+i/5u)*28u,sampling);
  let x=ox+i32(slot%28u)-10;
  let y=oy+i32(slot/28u);
  tile[slot]=sensorAt(min(x,i32(p[0])+9),min(y,i32(p[1])+19));
 }
 workgroupBarrier();
 if(sampling && selected && lane==0u){
  pixels[id.y*u32(p[0])+id.x]=bitcast<u32>(dot(develop(10,10,u32(p[3])),luma));
 }
 for(var i=lane;i<select(576u,0u,sampling);i+=64u){
  let tx=i32(i%24u)-8;
  let ty=i32(i/24u)-8;
  let x=clamp(ox+tx,0,i32(p[0])-1);
  let y=clamp(oy+ty,-i32(p[2]),i32(p[38])-1-i32(p[2]));
  let site=u32((x&1)+2*((y+i32(p[2]))&1))^u32(p[3]);
  let rgb=develop(x-ox+10,y-oy+10,site);
  working[i]=vec4f(rgb,dot(rgb,luma));
 }
 workgroupBarrier();
 let r=i32(p[37]);
 guided(lane,r,sampling);
 if(sampling){return;}
 if(id.x>=u32(p[0])||id.y>=u32(p[1])){return;}
 let i=(local.y+8u)*24u+local.x+8u;
 let outputIndex=id.y*u32(p[0])+id.x;

 let c=grade(spatial(lane,i,r));
 pixels[outputIndex]=pack4x8unorm(vec4f(userGrade(c).bgr,1));
}
