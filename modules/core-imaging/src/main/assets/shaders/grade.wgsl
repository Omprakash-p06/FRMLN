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
 if(p[27]<0){
  let linear=saturate(rgb);
  return select(1.055*pow(linear,vec3f(1/2.4))-0.055,12.92*linear,linear<=vec3f(0.0031308));
 }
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
