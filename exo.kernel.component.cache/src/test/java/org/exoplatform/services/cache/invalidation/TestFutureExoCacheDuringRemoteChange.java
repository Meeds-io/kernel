/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2026 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package org.exoplatform.services.cache.invalidation;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.exoplatform.services.cache.ExoCache;
import org.exoplatform.services.cache.concurrent.ConcurrentFIFOExoCache;
import org.exoplatform.services.cache.future.FutureExoCache;
import org.exoplatform.services.cache.future.Loader;

import junit.framework.TestCase;

/**
 * A value loaded on a node while another one changes it, on an asynchronously invalidated cache of two nodes.
 */
public class TestFutureExoCacheDuringRemoteChange extends TestCase
{
   private static final String KEY = "key";

   private final AtomicReference<String> database = new AtomicReference<>("former");

   private final AtomicInteger loads = new AtomicInteger();

   private final AtomicInteger writes = new AtomicInteger();

   private final CountDownLatch loading = new CountDownLatch(1);

   private final CountDownLatch release = new CountDownLatch(1);

   private boolean blockFirstLoad;

   private Runnable beforeWrite = () -> {
   };

   private Runnable afterWrite = () -> {
   };

   private AsyncInvalidationExoCache<String, String> writer;

   private AsyncInvalidationExoCache<String, String> reader;

   private ExecutorService executor;

   @Override
   protected void setUp() throws Exception
   {
      ReplicatedCache<String> writerNode = new ReplicatedCache<>();
      ReplicatedCache<String> readerNode = new ReplicatedCache<>();
      writerNode.other = readerNode;
      readerNode.other = writerNode;
      writer = new AsyncInvalidationExoCache<>(writerNode);
      reader = new AsyncInvalidationExoCache<String, String>(readerNode)
      {
         @Override
         public void putLocal(String key, String value)
         {
            writes.incrementAndGet();
            beforeWrite.run();
            super.putLocal(key, value);
            afterWrite.run();
         }
      };
      executor = Executors.newSingleThreadExecutor();
   }

   @Override
   protected void tearDown() throws Exception
   {
      release.countDown();
      executor.shutdownNow();
   }

   public void testAValueRemovedByAnotherNodeWhileItLoadsIsNotKept() throws Exception
   {
      assertAForgottenLoadIsNotKept(() -> writer.remove(KEY));
   }

   public void testAValueClearedByAnotherNodeWhileItLoadsIsNotKept() throws Exception
   {
      assertAForgottenLoadIsNotKept(() -> writer.clearCache());
   }

   public void testAReaderArrivingAfterTheRemovalStartsItsOwnLoad() throws Exception
   {
      FutureExoCache<String, String, Object> cache = futureCache(reader);
      blockFirstLoad = true;
      Future<String> former = executor.submit(() -> cache.get(null, KEY));
      assertTrue(loading.await(10, TimeUnit.SECONDS));

      database.set("new");
      writer.remove(KEY);

      assertEquals("new", cache.get(null, KEY));
      release.countDown();
      assertEquals("former", former.get(10, TimeUnit.SECONDS));
      assertEquals("new", reader.get(KEY));
   }

   public void testARemovalArrivingBeforeTheWriteLeavesNothing() throws Exception
   {
      FutureExoCache<String, String, Object> cache = futureCache(reader);
      beforeWrite = () -> changeOnAnotherNode();

      assertEquals("former", cache.get(null, KEY));

      beforeWrite = () -> {
      };
      assertNull(reader.get(KEY));
      assertEquals("new", cache.get(null, KEY));
      assertEquals(2, loads.get());
   }

   /**
    * Covers the order the removal handles by itself: the entry is stored when it
    * arrives, so the removal evicts it, whatever the load checks.
    */
   public void testARemovalArrivingAfterTheWriteLeavesNothing() throws Exception
   {
      FutureExoCache<String, String, Object> cache = futureCache(reader);
      afterWrite = () -> changeOnAnotherNode();

      assertEquals("former", cache.get(null, KEY));

      afterWrite = () -> {
      };
      assertNull(reader.get(KEY));
      assertEquals("new", cache.get(null, KEY));
   }

   public void testALoadNobodyForgetsIsKept() throws Exception
   {
      assertKept(reader);
   }

   public void testALoadOfACacheOfOneServerIsKept() throws Exception
   {
      assertKept(new ConcurrentFIFOExoCache<String, String>(100));
   }

   public void testALoadOfACacheThatAnnouncesNothingIsKept() throws Exception
   {
      @SuppressWarnings({"unchecked", "rawtypes"})
      ExoCache<String, String> synchronous = new InvalidationExoCache<>((ExoCache) new ReplicatedCache<String>());
      assertKept(synchronous);
   }

   private void assertKept(ExoCache<String, String> exoCache)
   {
      FutureExoCache<String, String, Object> cache = futureCache(exoCache);

      assertEquals("former", cache.get(null, KEY));
      assertEquals("former", cache.get(null, KEY));

      assertEquals(1, loads.get());
   }

   private void assertAForgottenLoadIsNotKept(Runnable change) throws Exception
   {
      FutureExoCache<String, String, Object> cache = futureCache(reader);
      blockFirstLoad = true;
      Future<String> former = executor.submit(() -> cache.get(null, KEY));
      assertTrue(loading.await(10, TimeUnit.SECONDS));

      database.set("new");
      change.run();
      release.countDown();

      assertEquals("former", former.get(10, TimeUnit.SECONDS));
      // The load is forgotten before it writes: it writes nothing
      assertEquals(0, writes.get());
      assertNull(reader.get(KEY));
      assertEquals("new", cache.get(null, KEY));
   }

   private void changeOnAnotherNode()
   {
      database.set("new");
      writer.remove(KEY);
   }

   private FutureExoCache<String, String, Object> futureCache(ExoCache<String, String> exoCache)
   {
      Loader<String, String, Object> loader = (context, key) -> {
         String value = database.get();
         if (loads.incrementAndGet() == 1 && blockFirstLoad)
         {
            loading.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
         }
         return value;
      };
      return new FutureExoCache<>(loader, exoCache);
   }
}
