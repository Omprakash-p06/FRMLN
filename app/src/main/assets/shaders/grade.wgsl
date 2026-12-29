fn node(base:u32,i:u32)->vec3f{
 let a=base+6u+3u*i;
 return vec3f(p[a],p[a+1u],p[a+2u]);
}
fn tetra(base:u32,n:u32,s:vec3f)->vec3f{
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
 return result;
}
fn userGrade(c:vec3f)->vec3f{
 if(p[31]==0){return c;}
 let base=u32(p[29]);
 let n=u32(p[30]);
 let lo=vec3f(p[base],p[base+1u],p[base+2u]);
 let hi=vec3f(p[base+3u],p[base+4u],p[base+5u]);
 let s=saturate((c-lo)/(hi-lo))*f32(n-1u);
 let result=tetra(base,n,s);
 return saturate(mix(c,result,p[31]));
}
fn grade(working:vec3f)->vec3f {
 let rgb=vec3f(dot(working,vec3f(2.034075868,-0.727334153,-0.306741715)),
 dot(working,vec3f(-0.228813164,1.23173013,-0.002916965)),
 dot(working,vec3f(-0.008569786,-0.153286654,1.16185644)))*p[28];
 var y=dot(rgb,vec3f(0.2126729,0.7151522,0.0721749));
 var curve=vec2f(1.24,0.18);
 if(p[27]==2){y=dot(rgb,vec3f(0.34,0.56,0.10));curve=vec2f(1.43,0.16);}
 if(p[27]==1){curve=vec2f(1.13,0.205);}
 if(y<=0){return vec3f(0);}
 let diff=rgb-y;
 let m=abs(diff);
 let d=diff/max(y,max(m.x,max(m.y,m.z)));
 let tRaw=1/(1+(1-curve.y)/curve.y*pow(0.18/y,curve.x));
 let base=40u+4u*u32(p[12]*p[13]);
 var direction=0.98*d;
 if(arrayLength(&p)>base){direction=tetra(base,33u,16*(1+d));}
 let c=saturate(vec3f(tRaw)+tRaw*(1-tRaw)*direction);
 return select(1.055*pow(c,vec3f(1/2.4))-0.055,12.92*c,c<=vec3f(0.0031308));
}
@compute @workgroup_size(16,16)
fn main(@builtin(global_invocation_id) id:vec3u,@builtin(local_invocation_id) local:vec3u) {
 // Sample one calibrated site per 16x16 square during the anchor pass.
 let lane=local.y*16u+local.x;
 let ox=i32(id.x-local.x);
 let oy=i32(id.y-local.y);
 let sampling=p[39]>0;
 let selected=(ox%16==0 && oy%16==0);
 let samples=select(1296u,select(25u,0u,selected),sampling);
 for(var i=lane;i<samples;i+=256u){
  let slot=select(i,8u+i%5u+(8u+i/5u)*36u,sampling);
  let x=ox+i32(slot%36u)-10;
  let y=oy+i32(slot/36u);
  tile[slot]=sensorAt(min(x,i32(p[0])+9),min(y,i32(p[1])+19));
 }
 workgroupBarrier();
 if(sampling){
  if(selected && lane==0u){
   pixels[(id.y/16u)*((u32(p[0])+15u)/16u)+id.x/16u]=bitcast<u32>(dot(develop(10,10,u32(p[3])),luma));
  }
  return;
 }

 for(var i=lane;i<1024u;i+=256u){
  let tx=i32(i%32u)-8;
  let ty=i32(i/32u)-8;
  let x=clamp(ox+tx,0,i32(p[0])-1);
  let y=clamp(oy+ty,-i32(p[2]),i32(p[38])-1-i32(p[2]));
  let site=u32((x&1)+2*((y+i32(p[2]))&1))^u32(p[3]);
  let rgb=develop(x-ox+10,y-oy+10,site);
  working[i]=dot(rgb,luma);
  if(tx>=-2 && tx<18 && ty>=-2 && ty<18){
   lines[u32((ty+2)*20+tx+2)]=rgb.rb-working[i];
  }
 }
 workgroupBarrier();

 let r=i32(p[37]);
 let i=(local.y+8u)*32u+local.x+8u;
 let restored=restore(i,(local.y+2u)*20u+local.x+2u);
 workgroupBarrier();

 // Guided filter passes inlined in main() so all workgroupBarrier() calls are top-level uniform.
 let invWindow=1.0/f32(2*r+1);
 for(var j=lane;j<768u;j+=256u){
  let idx=i32(j/24u)*32+4+i32(j%24u);
  var s=vec2f(0);
  for(var x=-r;x<=r;x++){
   let v=log2(max(working[u32(idx+x)],1e-4));
   s+=vec2f(v,v*v);
  }
  lines[j]=s*invWindow;
 }
 workgroupBarrier();
 for(var j=lane;j<576u;j+=256u){
  var s=vec2f(0);
  for(var y=-r;y<=r;y++){s+=lines[u32(i32(j)+96+y*24)];}
  s*=invWindow;
  let v=max(s.y-s.x*s.x,0);
  let a=v/(v+0.01);
  tile[2u*j]=a;
  tile[2u*j+1u]=(1-a)*s.x;
 }
 workgroupBarrier();
 for(var j=lane;j<384u;j+=256u){
  let idx=i32(j/16u)*24+4+i32(j%16u);
  var s=vec2f(0);
  for(var x=-r;x<=r;x++){
   let k=u32(2*(idx+x));
   s+=vec2f(tile[k],tile[k+1u]);
  }
  lines[j]=s*invWindow;
 }
 workgroupBarrier();

 if(id.x>=u32(p[0])||id.y>=u32(p[1])){return;}
 let outputIndex=id.y*u32(p[0])+id.x;
 let c=grade(spatial(lane,i,r,restored));
 pixels[outputIndex]=pack4x8unorm(vec4f(userGrade(c).bgr,1));
}
