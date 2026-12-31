var<workgroup> working:array<f32,1024>;
var<workgroup> lines:array<vec2f,768>;

fn residualAt(i:u32)->vec2f{return unpack2x16float(bitcast<u32>(tile[i]));}

fn restore(i:u32)->vec3f{
 let src=working[i];
 let variance=max(1e-8,p[32]*max(src,0)+p[33]);
 var rb=residualAt(i);
 var dySum=0.0;
 var coverage=0.0;
 for(var scaleIndex=0;scaleIndex<2;scaleIndex++){
  let step=select(1,6,scaleIndex==1);
  let radius=select(3,2,scaleIndex==1);
  var sum=vec2f(0);
  var norm=0.0;
  for(var y=-radius;y<=radius;y++){
   for(var x=-radius;x<=radius;x++){
    let j=u32(i32(i)+step*(32*y+x));
    let d=working[j]-src;
    let spatialWeight=exp(-f32(x*x+y*y)/6.0);
    let w=spatialWeight*exp(-d*d/(128*variance));
    sum+=w*residualAt(j); norm+=w;
    if(scaleIndex==0 && abs(x)<=2 && abs(y)<=2){
     let lw=spatialWeight*exp(-d*d/(6*max(variance,0.000045)));
     dySum+=lw*d; coverage+=lw;
    }
   }
  }
  rb=mix(rb,sum/norm,chromaBlend(scaleIndex,variance,lumaStrength(variance,src)));
 }
 let lum=src+lumaStrength(variance,src)*dySum/coverage;
 return vec3f(rb.x,-dot(rb,luma.rb)/luma.g,rb.y)+lum;
}

fn spatial(lane:u32,i:u32,r:i32,restored:vec3f)->vec3f{
 var ab=vec2f(0);
 for(var y=-r;y<=r;y++){ab+=lines[u32(i32(lane)+64+y*16)];}
 ab/=f32(2*r+1);
 let v=log2(max(working[i],1e-4));
 let q=ab.x*v+ab.y;
 let delta=smoothstep(0,0.015,working[i])*0.25*roll(max(p[35]-q,0),p[35]-p[34])-0.5*roll(max(q-p[35],0),p[36]-p[35])+0.15*(v-q);
 return restored*select(exp2(delta),1.0,p[27]<0);
}
