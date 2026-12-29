var<workgroup> tile: array<f32,1296>;

fn sampleAt(x:i32,y:i32)->f32 {return tile[u32(y*36+x)];}

@compute @workgroup_size(16,16)
fn main(@builtin(global_invocation_id) id:vec3u,@builtin(local_invocation_id) local:vec3u) {
 // Sample one calibrated site per 16x16 square during the anchor pass.
 let lane=local.y*16u+local.x;
 let ox=i32(id.x-local.x);
 let oy=i32(id.y-local.y);
 let sampling=p[39]>0;
 let samples=select(1296u,25u,sampling);
 for(var i=lane;i<samples;i+=256u){
  let slot=select(i,8u+i%5u+(8u+i/5u)*36u,sampling);
  let x=ox+i32(slot%36u)-10;
  let y=oy+i32(slot/36u);
  tile[slot]=sensorAt(min(x,i32(p[0])+9),min(y,i32(p[1])+19));
 }
 workgroupBarrier();
 if(sampling){
  if(lane==0u){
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
