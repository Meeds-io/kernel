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
package org.exoplatform.services.cache.future;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/**
 * One load of a {@link FutureCache}, shared by the readers that wait for it.
 */
class Retrieval<K, V, C> implements Callable<V>
{

   /** . */
   private final C context;

   /** . */
   private final K key;

   /** . */
   private final FutureCache<K, V, C> cache;

   /** . */
   final FutureTask<V> future;

   /** Set when the load was forgotten while it was running. */
   private volatile boolean invalidated;

   Retrieval(C context, K key, FutureCache<K, V, C> cache)
   {
      this.context = context;
      this.key = key;
      this.cache = cache;
      this.future = new FutureTask<V>(this);
   }

   /**
    * The value this load reads is not to be kept: the readers waiting for it still get it.
    */
   void invalidate()
   {
      this.invalidated = true;
   }

   public V call() throws Exception
   {
      // Retrieve the value from the loader
      V value = cache.loader.retrieve(context, key);

      // Cache it, it is made available to other threads (unless someone removes it). Another server's change is
      // announced, and the loads in flight forgotten, before it applies here: a load that was in flight then does not
      // leave its value, whatever the order of the two threads, as a value written before the removal is removed by
      // it, and one written after it finds the load forgotten once written
      if (value != null && !invalidated)
      {
         cache.putOnly(key, value);
         if (invalidated)
         {
            cache.removeOnly(key);
         }
      }
      return value;
   }
}
