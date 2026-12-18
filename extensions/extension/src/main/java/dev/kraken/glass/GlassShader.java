package dev.kraken.glass;

/** Kraken Messages V19.5 optical shader port. */
final class GlassShader {
    private GlassShader() {}
    static final String CODE =
        "uniform shader scene; uniform float chromatic;\n" +
        "uniform float4 bounds;\n" +
        "uniform float4 pill;\n" +
        "uniform float dark;\n" +
        "uniform float lift;\n" +
        "uniform float pad;\n" +
        "uniform float frost;\n" +
        "float2 capsule(float2 p,float4 b) {\n" +
        " float2 center=(b.xy+b.zw)*0.5;\n" +
        " float2 h=max((b.zw-b.xy)*0.5,float2(0.01));\n" +
        " float r=min(h.x,h.y);\n" +
        " float2 d=p-center;\n" +
        " float2 q=d-clamp(d,-(h-r),h-r);\n" +
        " return float2(length(q)-r,r);\n" +
        "}\n" +
        "float2 normalAt(float2 p,float4 b) {\n" +
        " float2 h=max((b.zw-b.xy)*0.5,float2(0.01));\n" +
        " float r=min(h.x,h.y);\n" +
        " float2 d=p-(b.xy+b.zw)*0.5;\n" +
        " float2 q=d-clamp(d,-(h-r),h-r);\n" +
        " return q/max(length(q),0.001);\n" +
        "}\n" +
        "half3 optical(float2 p,float4 b,float2 e,float strength,float split) {\n" +
        " float2 n=normalAt(p,b);\n" +
        " float x=clamp(-e.x/max(e.y*0.68,1.0),0.0,1.0);\n" +
        " float bend=e.y*strength*(1.0-sqrt(max(0.0,x*(2.0-x))));\n" +
        " float2 q=p-n*bend+float2(pad,pad);\n" +
        " float2 delta=n*bend*split*chromatic;\n" +
        " return half3(scene.eval(q+delta).r,scene.eval(q).g,scene.eval(q-delta).b);\n" +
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
        "half4 barAt(float2 p) {\n" +
        " float2 e=capsule(p,bounds);\n" +
        " float a=clamp(0.5-e.x,0.0,1.0);\n" +
        " half3 tint=mix(half3(0.97,0.98,1.0),half3(0.07,0.075,0.085),half(dark));\n" +
        " half3 c;\n" +
        " if(frost>0.5) { c=scene.eval(p+float2(pad,pad)).rgb; c=mix(c,tint,half(mix(0.38,0.52,dark))); c=rimLight(c,p,bounds,e,0.46); return half4(c*half(a),half(a)); }\n" +
        " c=optical(p,bounds,e,0.39,0.039);\n" +
        " c=mix(c,tint,half(mix(0.15,0.25,dark)));\n" +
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
        " half3 tint=mix(half3(0.97,0.98,1.0),half3(0.07,0.075,0.085),half(dark));\n" +
        " if(pill.z>pill.x && pill.w>pill.y) {\n" +
        "  float2 pe=capsule(p,pill);\n" +
        "  float pa=clamp(0.5-pe.x,0.0,1.0);\n" +
        "  if(pa>0.0) {\n" +
        "   if(frost>0.5) { half3 fc=mix(underAt(p),mix(half3(0.85),half3(0.38),half(dark)),half(0.55)); fc=rimLight(fc,p,pill,pe,0.34); return half4(fc*half(pa),half(pa))+outColor*half(1.0-pa); }\n" +
        "   float2 n=normalAt(p,pill);\n" +
        "   float x=clamp(-pe.x/max(pe.y*0.68,1.0),0.0,1.0);\n" +
        "   float bend=pe.y*(0.105+0.4125*lift)*(1.0-sqrt(max(0.0,x*(2.0-x))));\n" +
        "   float2 q=p-n*bend;\n" +
        "   float2 delta=n*bend*0.12*lift*chromatic;\n" +
        "   half3 lifted=half3(underAt(q+delta).r,underAt(q).g,underAt(q-delta).b);\n" +
        "   half3 rest=optical(p,pill,pe,0.105,0.0);\n" +
        "   rest=mix(rest,tint,half(mix(0.24,0.31,dark)));\n" +
        "   rest=mix(rest,mix(half3(0.50),half3(0.78),half(dark)),half(0.12));\n" +
        "   half3 pc=mix(rest,lifted,half(lift));\n" +
        "   pc=mix(pc,tint,half(0.06*lift));\n" +
        "   pc=rimLight(pc,p,pill,pe,0.34+0.42*lift);\n" +
        "   outColor=half4(pc*half(pa),half(pa))+outColor*half(1.0-pa);\n" +
        "  }\n" +
        " }\n" +
        " return outColor;\n" +
        "}";
    static final String ICONS =
        "uniform shader scene; uniform float chromatic; uniform float4 pill; uniform float lift; uniform float pad; half4 main(float2 uv) { float2 p=uv-float2(pad); float2 h=max((pill.zw-pill.xy)*0.5,float2(0.01)); float r=min(h.x,h.y); float2 d=p-(pill.xy+pill.zw)*0.5; float2 q=d-clamp(d,-(h-r),h-r); float len=length(q); float e=len-r; half4 orig=scene.eval(uv); if(e>=0.0) return orig; float2 n=q/max(len,0.001); float x=clamp(-e/max(r*0.68,1.0),0.0,1.0); float bend=r*(0.105+0.4125*lift)*(1.0-sqrt(max(0.0,x*(2.0-x)))); float mask=clamp(-e/2.0,0.0,1.0)*lift; float2 pos=uv-n*bend; float2 delta=n*bend*0.12*chromatic; half4 rr=scene.eval(pos+delta); half4 gg=scene.eval(pos); half4 bb=scene.eval(pos-delta); half a=max(rr.a,max(gg.a,bb.a)); half4 refr=half4(min(half3(rr.r,gg.g,bb.b),half3(a)),a); return mix(orig,refr,half(mask)); }";
}
