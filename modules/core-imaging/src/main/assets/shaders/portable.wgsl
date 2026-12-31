// Three independent dispatches. Only storage buffers cross dispatch boundaries.
// The RAW halo is 16 rows, calibrated halo 12, guided coefficients halo 4.
fn sampleAt(x:i32,y:i32)->f32 { return sensorAt(x,y); }

@compute @workgroup_size(8,8)
fn calibrate(@builtin(global_invocation_id) id:vec3u) {
 let width=u32(p[0]);
 let height=u32(p[1]);
 if(p[39]>0){
  if(id.x*16u>=width || id.y*16u>=height){return;}
  let rgb=develop(i32(id.x)*16,i32(id.y)*16+16,u32(p[3]));
  pixels[id.y*((width+15u)/16u)+id.x]=bitcast<u32>(dot(rgb,luma));
  return;
 }
 if(id.x>=width || id.y>=height+24u){return;}
 let row=clamp(i32(id.y)-12+i32(p[2]),0,i32(p[38])-1);
 let site=((id.x&1u)+2u*(u32(row)&1u))^u32(p[3]);
 let rgb=develop(i32(id.x),row-i32(p[2])+16,site);
 let i=4u*(id.y*width+id.x);
 pixels[i]=bitcast<u32>(rgb.r);
 pixels[i+1u]=bitcast<u32>(rgb.g);
 pixels[i+2u]=bitcast<u32>(rgb.b);
 pixels[i+3u]=bitcast<u32>(dot(rgb,luma));
}

fn offset(x:i32,y:i32)->u32 {
 return u32(y*i32(p[0])+clamp(x,0,i32(p[0])-1));
}

fn coefficient(x:i32,y:i32)->u32 {return 6u*u32(y*(i32(p[0])+8)+x+4);}

fn readFloat(i:u32)->f32 {return bitcast<f32>(raw[i]);}

@compute @workgroup_size(8,8)
fn filterBand(@builtin(global_invocation_id) id:vec3u) {
 if(id.x>=u32(p[0])+8u || id.y>=u32(p[1])+8u){return;}
 let x=i32(id.x)-4;
 let y=i32(id.y)+8;
 let center=4u*offset(x,y);
 let lum=readFloat(center+3u);
 let noise=max(1e-8,p[32]*max(lum,0)+p[33]);
 let r=i32(p[37]);
 var sum=vec3f(0);
 var norm=0.0;
 var moments=vec2f(0);
 for(var dy=-r;dy<=r;dy++){
  var line=vec2f(0);
  for(var dx=-r;dx<=r;dx++){
   let i=4u*offset(x+dx,y+dy);
   let v=readFloat(i+3u);
   let logY=log2(max(v,1e-4));
   line+=vec2f(logY,logY*logY);
  }
  moments+=line/f32(2*r+1);
 }
 moments/=f32(2*r+1);
 let variance=max(moments.y-moments.x*moments.x,0);
 let a=variance/(variance+0.01);
 let src=vec3f(readFloat(center),readFloat(center+1u),readFloat(center+2u));
 var chroma=src-lum;
 var dySum=0.0;
 var coverage=0.0;
 if(x>=0 && x<i32(p[0]) && y>=12 && y<i32(p[1])+12){
  for(var scaleIndex=0;scaleIndex<2;scaleIndex++){
   let step=select(1,6,scaleIndex==1);
   let radius=select(3,2,scaleIndex==1);
   sum=vec3f(0);norm=0;
   for(var dy=-radius;dy<=radius;dy++){
    for(var dx=-radius;dx<=radius;dx++){
     let i=4u*offset(x+step*dx,y+step*dy);
     let v=readFloat(i+3u);
     let d=v-lum;
     let sw=exp(-f32(dx*dx+dy*dy)/6.0);
     let w=sw*exp(-d*d/(128*noise));
     sum+=w*(vec3f(readFloat(i),readFloat(i+1u),readFloat(i+2u))-v);
     norm+=w;
     if(scaleIndex==0 && abs(dx)<=2 && abs(dy)<=2){
      let lw=sw*exp(-d*d/(6*max(noise,0.000045)));
      dySum+=lw*d;coverage+=lw;
     }
    }
   }
   chroma=mix(chroma,sum/norm,chromaBlend(scaleIndex,noise,lumaStrength(noise,lum)));
  }
 }
 let rgb=chroma+lum+lumaStrength(noise,lum)*dySum/max(1,coverage);
 let j=coefficient(x,y-8);
 pixels[j]=bitcast<u32>(a);
 pixels[j+1u]=bitcast<u32>((1-a)*moments.x);
 pixels[j+2u]=bitcast<u32>(rgb.r);
 pixels[j+3u]=bitcast<u32>(rgb.g);
 pixels[j+4u]=bitcast<u32>(rgb.b);
 pixels[j+5u]=bitcast<u32>(log2(max(lum,1e-4)));
}

@compute @workgroup_size(8,8)
fn finishBand(@builtin(global_invocation_id) id:vec3u) {
 if(id.x>=u32(p[0]) || id.y>=u32(p[1])){return;}
 let x=i32(id.x);
 let y=i32(id.y)+4;
 let r=i32(p[37]);
 var ab=vec2f(0);
 for(var dy=-r;dy<=r;dy++){
  var line=vec2f(0);
  for(var dx=-r;dx<=r;dx++){
   let k=coefficient(x+dx,y+dy);
   line+=vec2f(readFloat(k),readFloat(k+1u));
  }
  ab+=line/f32(2*r+1);
 }
 ab/=f32(2*r+1);
 let i=coefficient(x,y);
 let v=readFloat(i+5u);
 let q=ab.x*v+ab.y;
 let delta=smoothstep(0,0.015,exp2(v))*0.25*roll(max(p[35]-q,0),p[35]-p[34])-0.5*roll(max(q-p[35],0),p[36]-p[35])+0.15*(v-q);
 let rgb=vec3f(readFloat(i+2u),readFloat(i+3u),readFloat(i+4u));
 let c=userGrade(grade(rgb*select(exp2(delta),1.0,p[27]<0)));
 pixels[offset(x,y-4)]=pack4x8unorm(vec4f(c.bgr,1));
}
