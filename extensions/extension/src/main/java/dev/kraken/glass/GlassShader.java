package dev.kraken.glass;

/** Original AGSL capsule lens. The input is the recorded underlying view content. */
final class GlassShader {
    private GlassShader() {}
    static final String CODE =
        "uniform shader content;\n"+
        "uniform float4 rect;\n"+
        "uniform float blur; uniform float refraction; uniform float dispersion;\n"+
        "uniform float tint; uniform float dark; uniform float selected;\n"+
        "float sdf(float2 p,float2 b,float r){float2 q=abs(p)-(b-float2(r));return length(max(q,0.0))+min(max(q.x,q.y),0.0)-r;}\n"+
        "half4 sampleBlur(float2 p){\n"+
        " half4 s=content.eval(p)*0.24;\n"+
        " s+=(content.eval(p+float2(blur,0))+content.eval(p-float2(blur,0))+content.eval(p+float2(0,blur))+content.eval(p-float2(0,blur)))*0.12;\n"+
        " s+=(content.eval(p+float2(blur,blur))+content.eval(p-float2(blur,blur))+content.eval(p+float2(blur,-blur))+content.eval(p+float2(-blur,blur)))*0.07;return s;}\n"+
        "half4 main(float2 p){\n"+
        " float2 b=(rect.zw-rect.xy)*0.5;float2 local=p-(rect.xy+b);float r=min(b.x,b.y);\n"+
        " float d=sdf(local,b,r);float coverage=1.0-smoothstep(-0.8,0.8,d);\n"+
        " if(coverage<=0.0)return half4(0);\n"+
        " float2 q=local-clamp(local,-(b-float2(r)),b-float2(r));float2 n=q/max(length(q),0.01);\n"+
        " float edge=1.0-smoothstep(0.0, max(5.0,r*0.6),max(0.0,-d));\n"+
        " float2 uv=p-n*edge*refraction;half4 s=sampleBlur(uv);\n"+
        " if(dispersion>0.0){s.r=sampleBlur(uv+n*edge*dispersion).r;s.b=sampleBlur(uv-n*edge*dispersion).b;}\n"+
        " half3 color=mix(s.rgb,mix(half3(1),half3(0.07),half(dark)),half(tint));\n"+
        " float rim=(1.0-smoothstep(0.3,2.0,abs(d)))*(0.18+0.22*max(0.0,-n.y));\n"+
        " color=mix(color,half3(1),half(clamp(rim+selected*0.13,0.0,0.75)));\n"+
        " return half4(color*half(coverage),half(coverage));\n"+
        "}\n";
}
