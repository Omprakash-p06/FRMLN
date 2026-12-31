// Band coordinates include a reflected sixteen-row border uploaded by the host.
@group(0) @binding(0) var<storage,read> raw: array<u32>;
@group(0) @binding(1) var<storage,read> p: array<f32>;
@group(0) @binding(2) var<storage,read_write> pixels: array<u32>;

fn gain(i:u32,j:u32,c:u32)->f32 {
 return p[40u+4u*(i+j*u32(p[12]))+c];
}
fn rawCode(x:i32,y:i32)->f32 {
 let w=i32(p[0]);
 let index=u32(min(abs(x),2*w-2-abs(x))+w*y);
 return f32((raw[index/2u]>>((index%2u)*16u))&65535u);
}

fn guarded(x:i32,y:i32,black:f32)->f32 {
 let v=rawCode(x,y);
 var lo=65535.0;
 var hi=0.0;
 var sum=0.0;
 for(var j=-2;j<=2;j+=2){
  for(var i=-2;i<=2;i+=2){
   if(i!=0 || j!=0){
    let n=rawCode(x+i,y+j);
    lo=min(lo,n); hi=max(hi,n); sum+=n;
   }
  }
 }
 let span=p[8]-black;
 let noise=p[32]*max((sum*0.125-black)/span,0)+p[33];
 let limit=6*sqrt(max(noise,1e-8))*span;
 return select(v,sum*0.125,v>hi+limit || v<lo-limit);
}

fn lumaStrength(variance:f32,src:f32)->f32 {
 let base=40u+4u*u32(p[12]*p[13]);
 if(arrayLength(&p)<=base){return 0;}
 return p[base]*clamp(variance/0.000016,0.65,1.0)*(1-0.65*smoothstep(0.08,0.80,src));
}

fn chromaBlend(passIndex:i32,variance:f32,strength:f32)->f32 {
 let baseline=min(0.85,select(22.0,15.0,passIndex==1)*sqrt(variance));
 let targetBlend=select(0.98,0.65,passIndex==1);
 return baseline+max(0.0,targetBlend-baseline)*strength;
}

fn sensorAt(x0:i32,y:i32)->f32 {
 let w=i32(p[0]);
 let x=min(abs(x0),2*w-2-abs(x0));
 let row=y+i32(p[2])-16;
 let s=u32((x&1)+2*(row&1));
 let color=s^u32(p[3]);
 let c=select(color,1u+s/2u,color==1u||color==2u);
 let v=guarded(x,y,p[4u+s]);
 let extent=vec2f(p[12],p[13])-1;
 let uv=clamp((vec2f(f32(x),f32(row))-vec2f(p[14],p[15]))/vec2f(p[16],p[17]),vec2f(0),vec2f(1))*extent;
 let a=vec2u(uv);
 let b=min(a+1u,vec2u(extent));
 let f=fract(uv);
 let g=mix(mix(gain(a.x,a.y,c),gain(b.x,a.y,c),f.x),
           mix(gain(a.x,b.y,c),gain(b.x,b.y,c),f.x),f.y);
 return (v-p[4u+s])/(p[8]-p[4u+s])*g;
}

fn develop(x:i32,y:i32,site:u32)->vec3f {
 let z=sampleAt(x,y);
 let h=sampleAt(x-1,y)+sampleAt(x+1,y);
 let v=sampleAt(x,y-1)+sampleAt(x,y+1);
 let a=sampleAt(x-2,y)+sampleAt(x+2,y);
 let b=sampleAt(x,y-2)+sampleAt(x,y+2);
 let d=sampleAt(x-1,y-1)+sampleAt(x+1,y-1)+sampleAt(x-1,y+1)+sampleAt(x+1,y+1);
 let g=(8*z+4*(h+v)-2*(a+b))/16;
 let opposite=(12*z+4*d-3*(a+b))/16;
 let l=(10*z+8*h+b-2*(d+a))/16;
 let t=(10*z+8*v+a-2*(d+b))/16;

 var rgb=vec3f(z,g,opposite);
 if(site==3u){rgb=rgb.bgr;}
 if(site==1u){rgb=vec3f(l,z,t);}
 if(site==2u){rgb=vec3f(t,z,l);}
 let w=vec3f(p[9],p[10],p[11]);
 let n=rgb/w;
 let guard=smoothstep(0.98,1,max(rgb.r,max(rgb.g,rgb.b)))*smoothstep(0.95,1,min(n.r,min(n.g,n.b)));
 rgb-=guard*max(rgb-w,vec3f(0));
 return vec3f(dot(rgb,vec3f(p[18],p[19],p[20])),dot(rgb,vec3f(p[21],p[22],p[23])),
              dot(rgb,vec3f(p[24],p[25],p[26])));
}
