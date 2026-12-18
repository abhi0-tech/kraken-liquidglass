package dev.kraken.glass;

/** Kraken optical compositor: rounded refraction, adaptive tint and edge dispersion. */
final class GlassShader {
    private GlassShader() {}
    static final String CODE =
        "uniform shader scene; uniform float chromatic; uniform float strengthScale; uniform float roundness;\n" +
        "uniform float4 bounds;\n" +
        "uniform float4 pill;\n" +
        "uniform float dark;\n" +
        "uniform float lift;\n" +
        "uniform float pad;\n" +
        "uniform float frost; uniform float tintAmount;\n" +
        "float2 capsule(float2 p,float4 b) {\n" +
        " float2 center=(b.xy+b.zw)*0.5;\n" +
        " float2 h=max((b.zw-b.xy)*0.5,float2(0.01));\n" +
        " float r=min(h.x,h.y)*roundness;\n" +
        " float2 d=p-center;\n" +
        " float2 q=d-clamp(d,-(h-r),h-r);\n" +
        " return float2(length(q)-r,r);\n" +
        "}\n" +
        "float2 normalAt(float2 p,float4 b) {\n" +
        " float2 h=max((b.zw-b.xy)*0.5,float2(0.01));\n" +
        " float r=min(h.x,h.y)*roundness;\n" +
        " float2 d=p-(b.xy+b.zw)*0.5;\n" +
        " float2 q=d-clamp(d,-(h-r),h-r);\n" +
        " return q/max(length(q),0.001);\n" +
        "}\n" +
        "half3 optical(float2 p,float4 b,float2 e,float strength,float split) {\n" +
        " float2 n=normalAt(p,b);\n" +
        " float x=clamp(-e.x/max(e.y*0.68,1.0),0.0,1.0);\n" +
        " float bend=e.y*strength*strengthScale*(1.0-sqrt(max(0.0,x*(2.0-x))));\n" +
        " float2 q=p-n*bend+float2(pad,pad);\n" +
        " float2 delta=n*bend*split*chromatic;\n" +
        " if(chromatic<0.5 || split<0.001) return scene.eval(q).rgb; return half3(scene.eval(q+delta).r,scene.eval(q).g,scene.eval(q-delta).b);\n" +
        "}\n" +
        "half3 rimLight(half3 c,float2 p,float4 b,float2 e,float strength) {\n" +
        " float2 n=normalAt(p,b);\n" +
        " float line=clamp(1.0+e.x/max(e.y*0.055,1.0),0.0,1.0);\n" +
        " float glow=clamp(1.0+e.x/max(e.y*0.18,1.0),0.0,1.0);\n" +
        " float key=max(dot(n,float2(-0.7071,-0.7071)),0.0);\n" +
        " float fill=max(dot(n,float2(0.7071,0.7071)),0.0);\n" +
        " float edge=clamp(1.0-abs(e.x+0.9)/max(1.4,e.y*0.032),0.0,1.0);\n" +
        " float bevel=clamp(1.0-abs(e.x+2.0)/max(2.0,e.y*0.065),0.0,1.0);\n" +
        " float shade=strength*(1.0-dark)*(0.34+0.36*fill+0.14*(1.0-key))*max(edge,0.45*bevel);\n" +
        " c=mix(c,half3(0.36,0.40,0.46),half(shade));\n" +
        " float shine=strength*(0.24+0.76*max(key,0.68*fill))*max(line*line,0.42*glow*glow);\n" +
        " shine=max(shine,strength*(0.20+0.65*key)*bevel);\n" +
        " c=mix(c,mix(half3(1.0),half3(0.90,0.94,1.0),half(dark)),half(clamp(shine,0.0,1.0))); if(frost<0.5) { float2 h=max((b.zw-b.xy)*0.5,float2(1.0)); float2 u=(p-(b.xy+b.zw)*0.5)/h; float2 d=u-float2(-0.48,-0.72); float spot=exp(-3.0*dot(d,d)); float soft=clamp(1.0+e.x/max(e.y*0.45,1.0),0.0,1.0); float spec=clamp((0.045+0.055*lift)*spot+0.13*soft*soft*key,0.0,0.22); c=mix(c,mix(half3(1.0),half3(0.86,0.92,1.0),half(dark)),half(spec)); } return c;\n" +
        "}\n" +
        "half3 adaptiveTint(half3 c) {\n" +
        " float lum=dot(float3(c),float3(0.2126,0.7152,0.0722));\n" +
        " float weight=mix(0.24+0.36*(1.0-lum),0.36+0.80*smoothstep(0.28,0.90,lum),dark)*tintAmount;\n" +
        " return mix(c,mix(half3(0.96,0.97,0.99),half3(0.07,0.08,0.10),half(dark)),half(weight));\n" +
        "}\n" +
        "half4 barAt(float2 p) {\n" +
        " float2 e=capsule(p,bounds);\n" +
        " float a=clamp(0.5-e.x,0.0,1.0); if(a<=0.0) return half4(0.0);\n" +
        " half3 c;\n" +
        " if(frost>0.5) { c=adaptiveTint(scene.eval(p+float2(pad,pad)).rgb); c=rimLight(c,p,bounds,e,0.46); return half4(c*half(a),half(a)); }\n" +
        " c=adaptiveTint(optical(p,bounds,e,0.52,0.065));\n" +
        " c=rimLight(c,p,bounds,e,0.68);\n" +
        " return half4(c*half(a),half(a));\n" +
        "}\n" +
        "half3 underAt(float2 p) {\n" +
        " half4 bar=barAt(p);\n" +
        " return bar.rgb+scene.eval(p+float2(pad,pad)).rgb*(1.0-bar.a);\n" +
        "}\n" +
        "half4 main(float2 uv) {\n" +
        " float2 p=uv-float2(pad,pad);\n" +
        " half4 outColor=barAt(p);\n" +
        " if(pill.z>pill.x && pill.w>pill.y) {\n" +
        "  float2 pe=capsule(p,pill);\n" +
        "  float pa=clamp(0.5-pe.x,0.0,1.0);\n" +
        "  if(pa>0.0) {\n" +
        "   if(frost>0.5) { half3 fc=mix(underAt(p),mix(half3(0.85),half3(0.38),half(dark)),half(0.55)); fc=rimLight(fc,p,pill,pe,0.34); return half4(fc*half(pa),half(pa))+outColor*half(1.0-pa); }\n" +
        "   float2 n=normalAt(p,pill);\n" +
        "   float x=clamp(-pe.x/max(pe.y*(0.68+0.24*lift),1.0),0.0,1.0);\n" +
        "   float profile=mix(1.0-sqrt(max(0.0,x*(2.0-x))),pow(1.0-x,1.65),0.50+0.30*lift); float bend=pe.y*(0.17+0.92*lift)*strengthScale*profile;\n" +
        "   float2 q=p-n*bend;\n" +
        "   float2 delta=n*bend*(0.055+0.22*lift)*chromatic;\n" +
        "   half3 pc=underAt(q); if(chromatic>0.5) pc=half3(underAt(q+delta).r,pc.g,underAt(q-delta).b);\n" +
        "   pc=mix(pc,half3(1.0),half(0.047+0.025*lift));\n" +
        "   pc=rimLight(pc,p,pill,pe,0.40+0.42*lift);\n" +
        "   float ring=clamp(1.0-abs(pe.x+pe.y*0.105)/max(pe.y*0.12,1.0),0.0,1.0); float directional=abs(n.y)*0.65+0.35; pc=mix(pc,half3(0.96,0.97,1.0),half(ring*directional*(0.025+0.065*lift)));\n" +
        "   outColor=half4(pc*half(pa),half(pa))+outColor*half(1.0-pa);\n" +
        "  }\n" +
        " }\n" +
        " return outColor;\n" +
        "}";
    static final String ICONS =
        "uniform shader scene; uniform float chromatic; uniform float4 pill; uniform float lift; uniform float pad; uniform float strengthScale; uniform float roundness;\n" +
        "half4 main(float2 uv) {\n" +
        " half4 orig=scene.eval(uv); if(lift<=0.002 || pill.z<=pill.x || pill.w<=pill.y) return orig;\n" +
        " float2 p=uv-float2(pad); float2 h=max((pill.zw-pill.xy)*0.5,float2(0.01)); float r=min(h.x,h.y)*roundness; float2 d=p-(pill.xy+pill.zw)*0.5; float2 q=d-clamp(d,-(h-r),h-r); float len=length(q); float e=len-r;\n" +
        " if(e>=0.0) return orig; float2 n=q/max(len,0.001); float x=clamp(-e/max(r*(0.68+0.24*lift),1.0),0.0,1.0); float profile=mix(1.0-sqrt(max(0.0,x*(2.0-x))),pow(1.0-x,1.65),0.50+0.30*lift); float bend=r*(0.17+0.92*lift)*strengthScale*profile*lift; float mask=clamp(-e/1.5,0.0,1.0); float2 pos=uv-n*bend; float2 delta=n*bend*(0.07+0.20*lift)*chromatic; half4 gg=scene.eval(pos); half4 refr=gg; if(chromatic>0.5) { half4 rr=scene.eval(pos+delta); half4 bb=scene.eval(pos-delta); half a=max(rr.a,max(gg.a,bb.a)); refr=half4(min(half3(rr.r,gg.g,bb.b),half3(a)),a); } return mix(orig,refr,half(mask)); }";
    static final String PANEL =
        "uniform shader scene; uniform float2 size; uniform float radius; uniform float density; uniform float dark; uniform float strengthScale; uniform float chromatic; uniform float frost; uniform float pad;\n" +
        "half4 main(float2 uv){float2 p=uv-float2(pad); float2 h=size*0.5; float r=min(radius,min(h.x,h.y)); float2 d=p-h; float2 q=abs(d)-(h-r); float edge=length(max(q,0.0))+min(max(q.x,q.y),0.0)-r; float alpha=clamp(0.5-edge,0.0,1.0); if(alpha<=0.0)return half4(0.0); float2 n=sign(d)*max(q,0.0); if(length(n)<0.001)n= q.x>q.y?float2(sign(d.x),0.0):float2(0.0,sign(d.y)); n=n/max(length(n),0.001); float depth=min(36.0*density,0.30*min(size.x,size.y)); float profile=clamp(-edge/max(depth,1.0),0.0,1.0); float bend=depth*1.45*strengthScale*(1.0-sqrt(max(0.0,profile*(2.0-profile))))*(1.0-frost); float2 t=uv+n*bend; float2 delta=n*bend*0.10*chromatic; half3 c=scene.eval(t).rgb; if(chromatic>0.5)c=half3(scene.eval(t+delta).r,c.g,scene.eval(t-delta).b); half3 tint=mix(half3(0.98,0.98,0.99),half3(0.08,0.08,0.095),half(dark)); c=mix(c,tint,half(mix(0.42,0.37,dark))); float rim=clamp(1.0+edge/max(1.22*density,1.0),0.0,1.0); float shine=pow(clamp(abs(n.x+n.y)*0.7071,0.0,1.0),1.5); c=mix(c,half3(1.0),half(rim*shine*mix(0.30,0.13,dark))); return half4(c*half(alpha),half(alpha));}";
    // Color-key only the neutral background of the actual native menu surface.
    // The native source alpha, foreground glyphs, colorful icons, and dividers stay intact.
    static final String PANEL_COMPOSITE =
        "uniform shader scene; uniform shader backdrop; uniform float2 size; uniform float radius; uniform float density; uniform float dark; uniform float strengthScale; uniform float chromatic; uniform float opacity;\n"+
        "half4 main(float2 p){\n"+
        " half4 src=scene.eval(p); if(src.a<0.01)return src; float3 rgb=float3(src.rgb)/max(float(src.a),0.001);\n"+
        " float lo=min(rgb.r,min(rgb.g,rgb.b)); float hi=max(rgb.r,max(rgb.g,rgb.b)); float neutral=1.0-smoothstep(0.015,0.075,hi-lo);\n"+
        " float key=mix(smoothstep(0.86,0.985,lo),1.0-smoothstep(0.018,0.15,hi),dark)*neutral; if(key<0.005)return src;\n"+
        " float2 h=size*0.5; float r=min(radius,min(h.x,h.y)); float2 d=p-h; float2 q=abs(d)-(h-r); float e=length(max(q,0.0))+min(max(q.x,q.y),0.0)-r;\n"+
        " float alpha=clamp(0.5-e,0.0,1.0); if(alpha<=0.0)return src*half(1.0-key);\n"+
        " float2 n=sign(d)*max(q,0.0); if(length(n)<0.001)n=q.x>q.y?float2(sign(d.x),0.0):float2(0.0,sign(d.y)); n=n/max(length(n),0.001);\n"+
        " float depth=min(29.0*density,0.25*min(size.x,size.y)); float t=clamp(-e/max(depth,1.0),0.0,1.0);\n"+
        " float profile=mix(1.0-sqrt(max(0.0,t*(2.0-t))),pow(1.0-t,1.65),0.64); float bend=depth*1.32*strengthScale*profile;\n"+
        " float2 samplePos=p-n*bend; half3 c=backdrop.eval(samplePos).rgb; if(chromatic>0.5&&bend>0.25){float2 delta=n*bend*0.13; c=half3(backdrop.eval(samplePos+delta).r,c.g,backdrop.eval(samplePos-delta).b);}\n"+
        " float lum=dot(float3(c),float3(0.2126,0.7152,0.0722)); half3 tint=mix(half3(0.97,0.98,0.99),half3(0.06,0.065,0.075),half(dark));\n"+
        " float tintWeight=clamp(opacity+0.075*mix(1.0-lum,lum,dark),0.0,0.92); c=mix(c,tint,half(tintWeight));\n"+
        " float edge=clamp(1.0+e/max(1.25*density,1.0),0.0,1.0); float bevel=clamp(1.0+e/max(6.0*density,1.0),0.0,1.0); float highlight=max(dot(n,float2(-0.707,-0.707)),0.0);\n"+
        " c=mix(c,half3(0.96,0.97,1.0),half(edge*(0.10+0.24*highlight)+bevel*bevel*(0.025+0.07*highlight)));\n"+
        " half4 glass=half4(c*src.a,src.a)*half(alpha); return mix(src,glass,half(key));}";

    static final String GLOW =
        "uniform shader scene; uniform float halo; uniform float strength;\n"+
        "half4 main(float2 uv){half4 orig=scene.eval(uv); if(orig.a>=0.98 || halo<=0.0) return orig; "+
        "float2 dx=float2(halo,0.0); float2 dy=float2(0.0,halo); half4 neighbor=scene.eval(uv+dx); half4 other=scene.eval(uv-dx); if(other.a>neighbor.a)neighbor=other; other=scene.eval(uv+dy); if(other.a>neighbor.a)neighbor=other; other=scene.eval(uv-dy); if(other.a>neighbor.a)neighbor=other; half a=neighbor.a; "+
        "half edge=half(clamp(float(a)*strength,0.0,1.0))*(half(1.0)-orig.a); float lum=dot(float3(neighbor.rgb)/max(float(a),0.001),float3(0.2126,0.7152,0.0722)); half3 color=mix(half3(1.0),half3(0.0),half(step(0.45,lum))); return orig+half4(color*edge,edge);}";
}

