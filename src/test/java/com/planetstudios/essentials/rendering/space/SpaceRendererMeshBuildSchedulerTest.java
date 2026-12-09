package com.planetstudios.essentials.rendering.space;
import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
class SpaceRendererMeshBuildSchedulerTest {
 private static final java.util.concurrent.ThreadFactory FACTORY=r->{Thread t=new Thread(r,"space-renderer-test");t.setDaemon(true);return t;};
 private static SpaceRendererSectionManager.BuildToken token(){return new SpaceRendererSectionManager().beginBuild(new SpaceRendererSectionManager.SectionKey("minecraft:overworld",0,0,0));}
 @Test void boundsInflightUntilDrain()throws Exception{try(var s=new SpaceRendererMeshBuildScheduler<String>(1,1,FACTORY)){assertTrue(s.submit(token(),0,()->"mesh"));assertFalse(s.submit(token(),1,()->"overflow"));var r=s.pollCompletion(2,TimeUnit.SECONDS);assertNotNull(r);assertEquals("mesh",r.value());assertEquals(1,s.availableCapacity());}}
 @Test void prioritizesQueuedTasks()throws Exception{var started=new CountDownLatch(1);var release=new CountDownLatch(1);try(var s=new SpaceRendererMeshBuildScheduler<String>(1,3,FACTORY)){assertTrue(s.submit(token(),100,()->{started.countDown();release.await();return "running";}));assertTrue(started.await(2,TimeUnit.SECONDS));assertTrue(s.submit(token(),50,()->"low"));assertTrue(s.submit(token(),1,()->"high"));release.countDown();assertEquals("running",s.pollCompletion(2,TimeUnit.SECONDS).value());assertEquals("high",s.pollCompletion(2,TimeUnit.SECONDS).value());assertEquals("low",s.pollCompletion(2,TimeUnit.SECONDS).value());}}
 @Test void peekingDoesNotReleaseCapacityUntilTheCompletionIsConsumed()throws Exception{
  try(var scheduler=new SpaceRendererMeshBuildScheduler<String>(1,1,FACTORY)){
   assertTrue(scheduler.submit(token(),0,()->"mesh"));
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
   SpaceRendererMeshBuildScheduler.BuildResult<String> peek=null;
   while(peek==null&&System.nanoTime()<deadline){peek=scheduler.peekCompletion();Thread.yield();}
   assertNotNull(peek);
   assertEquals(0,scheduler.availableCapacity());
   assertSame(peek,scheduler.peekCompletion());
   assertSame(peek,scheduler.pollCompletion());
   assertEquals(1,scheduler.availableCapacity());
  }
 }
 @Test void capturesFailureAndKeepsWorkerAlive()throws Exception{try(var s=new SpaceRendererMeshBuildScheduler<String>(1,2,FACTORY)){assertTrue(s.submit(token(),0,()->{throw new IllegalStateException("broken");}));assertFalse(s.pollCompletion(2,TimeUnit.SECONDS).succeeded());assertTrue(s.submit(token(),0,()->"ok"));assertEquals("ok",s.pollCompletion(2,TimeUnit.SECONDS).value());}}
 @Test void startsWorkersOnlyWhenTheFirstBuildIsSubmitted()throws Exception{
  var created=new java.util.concurrent.atomic.AtomicInteger();
  java.util.concurrent.ThreadFactory factory=task->{created.incrementAndGet();Thread thread=new Thread(task,"lazy-space-renderer-test");thread.setDaemon(true);return thread;};
  try(var scheduler=new SpaceRendererMeshBuildScheduler<String>(1,2,factory)){
   assertEquals(0,created.get());
   assertTrue(scheduler.submit(token(),0,()->"mesh"));
   assertEquals(1,created.get());
   assertEquals("mesh",scheduler.pollCompletion(2,TimeUnit.SECONDS).value());
  }
 }
 @Test void rejectsInvalidConfig(){assertThrows(IllegalArgumentException.class,()->new SpaceRendererMeshBuildScheduler<String>(0,1,FACTORY));}
}
