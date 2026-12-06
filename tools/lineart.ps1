param([string]$src, [string]$outLines, [string]$outFill, [string]$preview)
Add-Type -AssemblyName System.Drawing
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'
using System; using System.Drawing; using System.Drawing.Imaging; using System.Collections.Generic; using System.Runtime.InteropServices;
public static class LineArt2 {
  static byte[] Get(Bitmap b, out int stride) {
    var d = b.LockBits(new Rectangle(0,0,b.Width,b.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
    stride = d.Stride; var a = new byte[stride*b.Height]; Marshal.Copy(d.Scan0, a, 0, a.Length); b.UnlockBits(d); return a; }
  static Bitmap Put(byte[] a, int w, int h) {
    var b = new Bitmap(w, h, PixelFormat.Format32bppArgb);
    var d = b.LockBits(new Rectangle(0,0,w,h), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
    Marshal.Copy(a, 0, d.Scan0, a.Length); b.UnlockBits(d); return b; }
  static Bitmap Scale(Bitmap s, int w, int h) {
    var o = new Bitmap(w, h, PixelFormat.Format32bppArgb);
    using (var g = Graphics.FromImage(o)) { g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic; g.PixelOffsetMode = System.Drawing.Drawing2D.PixelOffsetMode.HighQuality; g.DrawImage(s, 0, 0, w, h); }
    return o; }
  // white lines on black: the black that reaches the picture's edge without squeezing through a gap in the lines is background
  public static string Run(string src, string outLines, string outFill, string preview, int outW) {
    using (var raw = new Bitmap(src)) using (var b = new Bitmap(raw.Width, raw.Height, PixelFormat.Format32bppArgb)) {
      using (var g = Graphics.FromImage(b)) g.DrawImage(raw, 0, 0, raw.Width, raw.Height);
      int w = b.Width, h = b.Height, st; var px = Get(b, out st);
      var gray = new byte[w*h];
      for (int y=0;y<h;y++) for (int x=0;x<w;x++) { int i=y*st+x*4; gray[y*w+x]=(byte)((px[i]+px[i+1]*2+px[i+2])/4); }
      int R = 4; var wall = new bool[w*h];
      for (int y=0;y<h;y++) for (int x=0;x<w;x++) if (gray[y*w+x] > 70) for (int dy=-R;dy<=R;dy++) for (int dx=-R;dx<=R;dx++) { int xx=x+dx, yy=y+dy; if (xx>=0&&xx<w&&yy>=0&&yy<h) wall[yy*w+xx]=true; }
      var outside = new bool[w*h]; var q = new Queue<int>();
      for (int x=0;x<w;x++) { q.Enqueue(x); q.Enqueue((h-1)*w+x); } for (int y=0;y<h;y++) { q.Enqueue(y*w); q.Enqueue(y*w+w-1); }
      while (q.Count>0) { int k=q.Dequeue(); if (outside[k]||wall[k]) continue; outside[k]=true; int x=k%w,y=k/w;
        if (x>0) q.Enqueue(k-1); if (x<w-1) q.Enqueue(k+1); if (y>0) q.Enqueue(k-w); if (y<h-1) q.Enqueue(k+w); }
      // the wall was thickened by R; give that rim back to the outside so the fill hugs the outline
      for (int pass=0; pass<R; pass++) { var nx=(bool[])outside.Clone(); for (int y=1;y<h-1;y++) for (int x=1;x<w-1;x++) { int k=y*w+x; if (!outside[k] && gray[k] <= 70 && (outside[k-1]||outside[k+1]||outside[k-w]||outside[k+w])) nx[k]=true; } outside=nx; }
      int x0=w,x1=0,y0=h,y1=0;
      for (int y=0;y<h;y++) for (int x=0;x<w;x++) if (!outside[y*w+x]) { if (x<x0)x0=x; if (x>x1)x1=x; if (y<y0)y0=y; if (y>y1)y1=y; }
      int pad=10; x0=Math.Max(0,x0-pad); y0=Math.Max(0,y0-pad); x1=Math.Min(w-1,x1+pad); y1=Math.Min(h-1,y1+pad);
      int cw=x1-x0+1, ch=y1-y0+1; var ln=new byte[cw*ch*4]; var fl=new byte[cw*ch*4];
      for (int y=0;y<ch;y++) for (int x=0;x<cw;x++) { int k=(y+y0)*w+(x+x0); int i=(y*cw+x)*4;
        int a=(gray[k]-22)*255/140; if (a<0)a=0; if (a>255)a=255;
        ln[i]=255; ln[i+1]=255; ln[i+2]=255; ln[i+3]=(byte)a;
        fl[i]=255; fl[i+1]=255; fl[i+2]=255; fl[i+3]=(byte)(outside[k]?0:255); }
      int oh = outW*ch/cw;
      using (var L=Put(ln,cw,ch)) using (var F=Put(fl,cw,ch)) using (var Ls=Scale(L,outW,oh)) using (var Fs=Scale(F,outW,oh)) {
        Ls.Save(outLines, ImageFormat.Png); Fs.Save(outFill, ImageFormat.Png);
        using (var p=new Bitmap(outW,oh,PixelFormat.Format32bppArgb)) { using (var g=Graphics.FromImage(p)) { g.Clear(Color.FromArgb(11,13,16));
            var cm=new ColorMatrix(new float[][]{ new float[]{0.2f,0,0,0,0}, new float[]{0,0.25f,0,0,0}, new float[]{0,0,0.43f,0,0}, new float[]{0,0,0,0.6f,0}, new float[]{0,0,0,0,1}});
            var ia=new ImageAttributes(); ia.SetColorMatrix(cm); g.DrawImage(Fs,new Rectangle(0,0,outW,oh),0,0,outW,oh,GraphicsUnit.Pixel,ia);
            var cm2=new ColorMatrix(new float[][]{ new float[]{0.66f,0,0,0,0}, new float[]{0,0.70f,0,0,0}, new float[]{0,0,0.78f,0,0}, new float[]{0,0,0,1,0}, new float[]{0,0,0,0,1}});
            var ib=new ImageAttributes(); ib.SetColorMatrix(cm2); g.DrawImage(Ls,new Rectangle(0,0,outW,oh),0,0,outW,oh,GraphicsUnit.Pixel,ib);
            using (var pen=new Pen(Color.FromArgb(70,255,160,0))) { for (int i=1;i<10;i++) { g.DrawLine(pen, outW*i/10, 0, outW*i/10, oh); g.DrawLine(pen, 0, oh*i/10, outW, oh*i/10); } } }
          p.Save(preview, ImageFormat.Png); } }
      return w+"x"+h+" crop "+cw+"x"+ch+" out "+outW+"x"+oh; } }
}
'@
[LineArt2]::Run($src, $outLines, $outFill, $preview, 1500)
