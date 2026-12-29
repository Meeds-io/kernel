/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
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

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;

/**
 * A future cache that prevents the loading of the same resource twice. This should be used when the resource
 * to load is very expensive or cannot be concurrently retrieved (like a classloading). 
 *
 */
public abstract class FutureCache<K, V, C>
{

   /** . */
   final Loader<K, V, C> loader;

   /** . */
   private final ConcurrentMap<K, Retrieval<K, V, C>> futureEntries;

   /** . */
   private static final Log LOG = ExoLogger.getLogger("exo.kernel.component.cache.FutureCache");


   public FutureCache(Loader<K, V, C> loader)
   {
      this.loader = loader;
      this.futureEntries = new ConcurrentHashMap<K, Retrieval<K, V, C>>();
   }

   protected abstract V get(K key);

   protected abstract void put(K key, V value);

   protected abstract void putOnly(K key, V value);

   /**
    * Removes, from this server only, the value a load wrote while it was forgotten. Does nothing by default.
    *
    * @param key the key of the value
    */
   protected void removeOnly(K key)
   {
   }

   /**
    * Forgets the load in flight for one key: its value still goes to the readers waiting for it but is not kept, and a
    * reader arriving after starts a new load. To call before a change of the key applies to the cache.
    *
    * @param key the key whose load in flight is forgotten
    */
   public void removeFuture(K key)
   {
      Retrieval<K, V, C> retrieval = futureEntries.remove(key);
      if (retrieval != null)
      {
         retrieval.invalidate();
      }
   }

   /**
    * Forgets every load in flight, as {@link #removeFuture(Object)} does for one.
    */
   public void clearFutures()
   {
      // Each load leaves the map with its invalidation, so that a load registered meanwhile is never dropped from the
      // map without it
      futureEntries.keySet().forEach(this::removeFuture);
   }

   /**
    * Perform a cache lookup for the specified key within the specified context.
    * When the value cannot be loaded (because it does not exist or it failed or anything else that
    * does not come to my mind), the value null is returned.
    *
    * @param context the context in which the resource is accessed
    * @param key the key identifying the resource
    * @return the value
    */
   public final V get(final C context, final K key)
   {
      // First we try a simple cache get
      V value = get(key);

      // If it does not succeed then we go through a process that will avoid to load
      // the same resource concurrently
      if (value == null)
      {
         // Create our future
         Retrieval<K, V, C> retrieval = new Retrieval<K, V, C>(context, key, this);

         // This boolean means we inserted in the local
         boolean inserted = true;

         //
         try
         {
            Retrieval<K, V, C> phantom = futureEntries.putIfAbsent(key, retrieval);

            // Use the value that could have been inserted by another thread
            if (phantom != null)
            {
               retrieval = phantom;
               inserted = false;
            }
            else
            {
               retrieval.future.run();
            }

            // Returns the value
            value = retrieval.future.get();
         }
         catch (ExecutionException e)
         {
            LOG.error("Computing of resource " + key + " threw an exception", e.getCause());
         }
         catch (Exception e)
         {
            LOG.error("Retrieval of resource " + key + " threw an exception", e);
         }
         finally
         {
            // Clean up the per key map but only if our insertion succeeded and with our future
            if (inserted)
            {
               futureEntries.remove(key, retrieval);
            }
         }
      }

      //
      return value;
   }
}
