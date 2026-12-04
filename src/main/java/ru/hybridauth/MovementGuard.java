package ru.hybridauth;
import java.util.function.LongSupplier;

final class MovementGuard {
  private final double x,y,z;private final PacketBudget corrections;
  MovementGuard(double x,double y,double z,int rate,LongSupplier clock){this.x=x;this.y=y;this.z=z;corrections=new PacketBudget(rate,1,clock);}
  boolean shouldCorrect(double px,double py,double pz){
    if(!Double.isFinite(px)||!Double.isFinite(py)||!Double.isFinite(pz))throw new IllegalArgumentException("Invalid position");
    double dx=px-x,dy=py-y,dz=pz-z;
    return dx*dx+dy*dy+dz*dz>0.01&&corrections.take();
  }
}
