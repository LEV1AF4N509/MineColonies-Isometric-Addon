package ru.colonyplan;
import org.joml.Vector3f;

public class CameraTest {
    static void same(double n,double m,double eps) {
        if(Math.abs(n-m)>eps) throw new AssertionError(n+" vs "+m);
    }
    public static void main(String[] args) {
        IsoCamera c=new IsoCamera();
        c.midX=253; c.midY=169;
        int n=0;
        for(int t=0;t<360;t++) for(double s:new double[]{1.5,4,10,24}) {
            c.x=1000001.3; c.y=93; c.z=-69999.8;
            c.setAngle(t); c.zoom=s;
            for(int i=-100;i<100;i++) {
                int x=1000000+i,y=99+(i%13),z=-69999-i/3;
                double u=c.screenX(x,z),v=c.screenY(x,y,z);
                same(x,c.worldX(u,v,y),1e-8);
                same(z,c.worldZ(u,v,y),1e-8);
                var m=c.matrix(x,0,z).transformPosition(new Vector3f(0,y,0));
                same(u,m.x,.002); same(v,m.y,.002);
                same(c.depth(x,y,z),m.z,.002);
                var vertex=new Vector3f(.25f,1.8f,-.5f).rotate(UnitModels.view(c));
                same(c.depth(x+.25,y+1.8,z-.5),m.z+vertex.z,.002);
                same(c.screenX(x+.25,z-.5),m.x+s*vertex.x,.002);
                same(c.screenY(x+.25,y+1.8,z-.5),m.y-s*vertex.y,.002);
                n++;
            }
            double a=c.worldX(12,13,71),b=c.worldZ(12,13,71);
            c.scale(12,13,1.2);
            same(12,c.screenX(a,b),1e-6);same(13,c.screenY(a,71,b),1e-6);
            c.drag(33,-37);
            same(45,c.screenX(a,b),1e-6);same(-24,c.screenY(a,71,b),1e-6);
        }
        System.out.println("OK: "+n+" projection, inverse, entity depth and GPU checks, all zoom and pan checks.");
    }
}
