package ru.colonyplan;

import org.joml.Matrix4f;


/** Orthogonal axes: horizontal, screen-down and towards the eye. */
final class IsoCamera {
    static final double A = 1 / Math.sqrt(2), B = 1 / Math.sqrt(6), C = 1 / Math.sqrt(3);
    double x,y,z, zoom = 5, midX, midY;
    boolean overhead;
    private double angle, u=1, v=1;
    double angle() {return angle;}
    void setAngle(double degrees) {
        angle=((degrees%360)+360)%360;
        double radians=Math.toRadians(angle);
        u=Math.cos(radians)-Math.sin(radians);
        v=Math.cos(radians)+Math.sin(radians);
    }
    void rotate(double delta) {setAngle(angle+delta);}
    int quadrant() {return (int)Math.round(angle/90)&3;}
    private double u() {return u;}
    private double v() {return v;}
    double screenX(double wx, double wz) {return midX + zoom*(overhead?wx-x:A*(u()*(wx-x)-v()*(wz-z)));}
    double depth(double wx,double wy,double wz) {return C*(v*(wx-x)+(wy-y)+u*(wz-z));}
    double screenY(double wx, double wy, double wz) {return midY + zoom*(overhead?wz-z:B*(v()*(wx-x)+u()*(wz-z)-2*(wy-y)));}
    double worldX(double sx, double sy, double plane) {
        if(overhead) return x+(sx-midX)/zoom;
        return x + (u()*(sx-midX)/A + v()*(sy-midY)/B)/(2*zoom) + v()*(plane-y);
    }
    double worldZ(double sx, double sy, double plane) {
        if(overhead) return z+(sy-midY)/zoom;
        return z + (-v()*(sx-midX)/A + u()*(sy-midY)/B)/(2*zoom) + u()*(plane-y);
    }
    void drag(double dx, double dy) {
        x = worldX(midX-dx,midY-dy,y);
        z = worldZ(midX-dx,midY-dy,y);
    }
    void scale(double sx, double sy, double factor) {
        double oldX = worldX(sx,sy,y), oldZ = worldZ(sx,sy,y);
        zoom = Math.clamp(zoom*factor, 1.5, 24.0);
        x += oldX-worldX(sx,sy,y);
        z += oldZ-worldZ(sx,sy,y);
    }
    Matrix4f matrix(int ox, int oy, int oz) {
        if(overhead) return new Matrix4f((float)zoom,0,0,0, 0,0,1,0, 0,(float)zoom,0,0,
                (float)midX,(float)midY,0,1).translate((float)(ox-x),(float)(oy-y),(float)(oz-z));
        // Keep depth independent of zoom so a large colony stays between the GUI clipping planes.
        float a=(float)(A*zoom), b=(float)(B*zoom), c=(float)C;
        float ux=(float)u, vz=(float)v;
        return new Matrix4f(ux*a,vz*b,vz*c,0, 0,-2*b,c,0, -vz*a,ux*b,ux*c,0,
                (float)midX,(float)midY,0,1).translate((float)(ox-x),(float)(oy-y),(float)(oz-z));
    }
}
