fn grade(working:vec3f)->vec3f {
 let rgb=vec3f(dot(working,vec3f(2.034075868,-0.727334153,-0.306741715)),
 dot(working,vec3f(-0.228813164,1.23173013,-0.002916965)),
 dot(working,vec3f(-0.008569786,-0.153286654,1.16185644)))*p[28];
 var y=dot(rgb,vec3f(0.2126729,0.7151522,0.0721749));
 var curve=vec2f(1.24,0.18);
 if(p[27]==2){y=dot(rgb,vec3f(0.34,0.56,0.10));curve=vec2f(1.43,0.16);}
 if(y<=0){return vec3f(0);}
 let diff=rgb-y;
 let m=abs(diff);
 let d=diff/max(y,max(m.x,max(m.y,m.z)));
 var direction=0.98*d;
 if(p[27]==1){
 curve=vec2f(1.13,0.205);
 let warm=saturate(3*(d.r-d.g))*saturate(4*(d.g-d.b));
 let green=saturate(2*(d.g-max(d.r,d.b)));
 direction=(0.81+0.15*warm-0.18*green)*d+(1-warm)*vec3f(-0.026,0.006,0.033)+green*vec3f(0.045,-0.025,0.06);
 }
 if(p[27]==2){direction=vec3f(0);}
 let t=1/(1+(1-curve.y)/curve.y*pow(0.18/y,curve.x));
 let c=saturate(vec3f(t)+t*(1-t)*direction);
 return select(1.055*pow(c,vec3f(1/2.4))-0.055,12.92*c,c<=vec3f(0.0031308));
}
@compute @workgroup_size(8,8)
fn main(@builtin(global_invocation_id) id:vec3u,@builtin(local_invocation_id) local:vec3u) {
 // Load each shaded mosaic value once, including the 2-pixel halo.
 for(var i=local.y*8u+local.x;i<144u;i+=64u){
   let x=i32(id.x-local.x+i%12u)-2;
   let y=i32(id.y-local.y+i/12u);
   tile[i]=sensorAt(min(x,i32(p[0])+1),min(y,i32(p[1])+3));
 }
 workgroupBarrier();
 if(id.x>=u32(p[0])||id.y>=u32(p[1])){return;}
 let site=((id.x&1u)+2u*((id.y+u32(p[2]))&1u))^u32(p[3]);
 let c=grade(spatial(develop(i32(local.x)+2,i32(local.y)+2,site)));
 pixels[id.y*u32(p[0])+id.x]=pack4x8unorm(vec4f(c.bgr,1));
}
