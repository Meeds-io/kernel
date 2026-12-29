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
package org.exoplatform.services.cache.invalidation;

import org.exoplatform.services.cache.CacheListener;
import org.exoplatform.services.cache.CacheListenerContext;
import org.exoplatform.services.cache.CachedObjectSelector;
import org.exoplatform.services.cache.ClusterCachedObjectSelector;
import org.exoplatform.services.cache.ExoCache;
import org.exoplatform.services.cache.ObjectCacheInfo;
import org.exoplatform.services.cache.RemoteChangeListener;
import org.exoplatform.services.cache.concurrent.ConcurrentFIFOExoCache;
import org.exoplatform.services.cache.concurrent.ListenerContext;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * This implementation of {@link ExoCache} will behave exactly the same way as {@link ConcurrentFIFOExoCache}
 * except in case of a cache change, indeed the modifications will be first applied locally
 * then it will be invalidated over the cluster asynchronously to limit the performance impact
 * on the local cluster node.
 * This class can be used as a drop-in replacement for {@link ConcurrentFIFOExoCache} in a cluster environment.
 * <p>
 * A clear and a selection of a {@link ClusterCachedObjectSelector} reach the other nodes as entries of the replicated
 * cache, keyed by the marker of a clear or by the selector. Each stays there until it expires or the replicated cache
 * evicts it, and takes one slot of its size, as the hash of a key does: one entry for the clears, one per distinct
 * selection, equal selectors sharing theirs. A full replicated cache evicts entries, a marker or a hash alike, by its
 * eviction policy, which on Infinispan chooses by frequency and recency rather than by age; an evicted hash leaves the
 * local value in place, and the next change of its key reaches every node as a put.
 */

public class AsyncInvalidationExoCache<K extends Serializable, V> extends ConcurrentFIFOExoCache<K, V>
{
    private static final Log LOG = ExoLogger.getLogger(AsyncInvalidationExoCache.class);

    /**
     * Replicated cache used to synchronise local cache
     */
    private final ExoCache<K, HashCode<V>> replicatedCache;

    /**
     * Hash Code object used to remove remote entry if not exist on replicated cache
     */
    private final HashCode<V> invalidationHashCodeObject = new HashCode<V>((V) new String("NULL_OBJECT_INVALIDATION"));

    private final int invalidationHashCode = invalidationHashCodeObject.hashCode();

    /**
     * Told of the changes of the other nodes
     */
    private final List<RemoteChangeListener<? super K>> remoteChangeListeners = new CopyOnWriteArrayList<>();

    public AsyncInvalidationExoCache(ExoCache<K, HashCode<V>> replicatedCache)
    {
        this.replicatedCache = replicatedCache;

        //configure local cache
        setMaxSize(replicatedCache.getMaxSize());
        setName(replicatedCache.getName());
        setLiveTime(replicatedCache.getLiveTime());
        setLabel(replicatedCache.getLabel());
        setLogEnabled(replicatedCache.isLogEnabled());

        //add add Cache Listener
        this.replicatedCache.addCacheListener(new InvalidationListener());
    }

    @Override
    public void addRemoteChangeListener(RemoteChangeListener<? super K> listener)
    {
        if (listener == null)
        {
            throw new IllegalArgumentException("The listener cannot be null");
        }
        remoteChangeListeners.add(listener);
    }

    @Override
    public void put(K key, V value) throws NullPointerException
    {
        HashCode<V> hashCode= new HashCode<V>(value);
        LOG.debug(getName() + "  PUT KEY " + key+ " hash "+ hashCode);
        super.put(key, value);

        //Invalidate remote key async way
        replicatedCache.put(key, hashCode);

    }

    @Override
    public void putLocal(K key, V value) throws NullPointerException
    {
        LOG.debug(getName() + " PUT Local  KEY " + key);
        // A load: the listeners are notified of a local put, which they may not handle as a write
        super.putLocal(key, value);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void clearCache()
    {
        LOG.debug(getName() + "  CLEAR");
        super.clearCache();
        replicatedCache.put((K) ClearMarker.INSTANCE, newChange());
    }

    @Override
    @SuppressWarnings("unchecked")
    public void select(CachedObjectSelector<? super K, ? super V> selector) throws Exception
    {
        if (selector instanceof ClusterCachedObjectSelector)
        {
            LOG.debug(getName() + "  SELECT " + selector);
            removeSelected(selector);
            // The other nodes hold entries this one does not: each of them removes the ones it selects
            replicatedCache.put((K) selector, newChange());
        }
        else
        {
            super.select(selector);
            // A selector of another kind does not reach the other nodes: they lose all their entries instead
            replicatedCache.put((K) ClearMarker.INSTANCE, newChange());
        }
    }

    /**
     * Removes the entries of this node the selector selects, without notifying the other nodes
     */
    private void removeSelected(CachedObjectSelector<? super K, ? super V> selector) throws Exception
    {
        super.select(new CachedObjectSelector<K, V>()
        {
            @Override
            public boolean select(K key, ObjectCacheInfo<? extends V> ocinfo)
            {
                return selector.select(key, ocinfo);
            }

            @Override
            public void onSelect(ExoCache<? extends K, ? extends V> cache, K key, ObjectCacheInfo<? extends V> ocinfo)
            {
                removeLocal(key);
            }
        });
    }

    /**
     * @return a new hash at each call, so that every change put under the same key is one the other nodes are
     *         notified of
     */
    @SuppressWarnings("unchecked")
    private HashCode<V> newChange()
    {
        return new HashCode<V>((V) UUID.randomUUID().toString());
    }

    @Override
    public V remove(Serializable key) throws NullPointerException
    {
        LOG.debug(getName() + "  Remove KEY " + key);
        V value =  super.remove(key);
        // A remove reaches only the nodes whose replicated cache still holds the key, and each node evicts its own
        // keys: a loader put the entry in the local cache of a node whatever its replicated cache holds. A put reaches
        // every node, so invalidationHashCodeObject does
        replicatedCache.put((K) key, invalidationHashCodeObject);
        return value;
    }

    @Override
    public void removeLocal(Serializable key) throws NullPointerException
    {
        LOG.debug(getName() + "  Remove Local KEY " + key);
        super.remove(key);
    }

    @Override
    public void putMap(Map<? extends K, ? extends V> objs) throws NullPointerException, IllegalArgumentException
    {
        if (objs == null)
        {
            throw new IllegalArgumentException("No null map accepted");
        }

        super.putMap(objs);

        Map<K, HashCode<V>> map = new LinkedHashMap<K, HashCode<V>>();
        for (Map.Entry<? extends K, ? extends V> entry : objs.entrySet())
        {
            if (entry.getKey() == null)
            {
                throw new IllegalArgumentException("No null cache key accepted");
            }
            else if (entry.getValue() == null)
            {
                throw new IllegalArgumentException("No null cache value accepted");
            }
            map.put(entry.getKey(), new HashCode<V>(entry.getValue()));
        }
        replicatedCache.putAsyncMap(map);
    }

    /**
     * Tells the listeners of a change of another node, which this node has not applied yet: a failing listener stops
     * neither the change nor the other listeners
     */
    private void announce(Consumer<RemoteChangeListener<? super K>> change)
    {
        for (RemoteChangeListener<? super K> listener : remoteChangeListeners)
        {
            try
            {
                change.accept(listener);
            }
            catch (Exception e)
            {
                LOG.warn("Cannot execute the RemoteChangeListener properly on the cache " + getName(), e);
            }
        }
    }

    private class InvalidationListener implements CacheListener<K, HashCode<V>>
    {
        @Override
        public void onExpire(CacheListenerContext context, K key, HashCode<V> obj) throws Exception
        {
        }

        @Override
        public void onRemove(CacheListenerContext context, K key, HashCode<V> obj) throws Exception
        {
            LOG.debug(getName() + " ON onRemove KEY " + key);
            removeLocal(key);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void onPut(CacheListenerContext context, K key, HashCode<V> obj) throws Exception
        {
            V value = obj == null ? null : obj.getValue();
            if (key == ClearMarker.INSTANCE)
            {
                // Another node cleared its cache: the local entries go, without a clear of the others. A change
                // reaches the other nodes as its hash alone: the node that holds its value made it, and applied it
                if (value == null)
                {
                    LOG.debug(getName() + " ON PUT clear marker");
                    announce(RemoteChangeListener::onRemoteClear);
                    AsyncInvalidationExoCache.super.clearCache();
                }
                return;
            }
            if (key instanceof ClusterCachedObjectSelector)
            {
                // Another node selected entries to remove: the local ones it selects go, from this node only
                if (value == null)
                {
                    LOG.debug(getName() + " ON PUT selection " + key);
                    // The keys being loaded, which this cache does not know, may be among the removed ones
                    announce(RemoteChangeListener::onRemoteClear);
                    removeSelected((CachedObjectSelector<? super K, ? super V>)key);
                }
                return;
            }
            if (value != null)
            {
                // A change of this node, which applied it and notified its listeners: a hash reaches the other nodes
                // without its value
                return;
            }
            // Before this node applies the change, or finds it holds the value already
            announce(remote -> remote.onRemoteChange(key));
            if(obj.hashCode() == invalidationHashCode)
            {
                LOG.debug(getName() + " ON PUT invalidationHashCode KEY " + key+ " hashCode "+ obj.hashCode());
                removeLocal(key);
                return;
            }

            // we assume that it is a remote put since the value is not inside the HashCode object
            V currentValue = get(key);
            if (currentValue != null && currentValue.hashCode() == obj.hashCode())
            {
                LOG.debug(getName() + " ON PUT equal hash KEY " + key+ " hashCode "+ obj.hashCode());

                // We assume that it is the same value: nothing changes locally, so no listener is notified. The put
                // of this node comes back so too when another node owns the segment of its key and applies it first
                return;
            }
            LOG.debug(getName() + " ON PUT not equal hash KEY " + key+ " hashCode "+ obj.hashCode());

            value =  null;
            // A new value has been added to the cache so we invalidate the local one
            removeLocal(key);

            for (ListenerContext<? super K, ? super V> listener : getListeners() )
                try
                {
                    listener.onPut(key, value);
                }
                catch (Exception e)
                {
                    if (LOG.isWarnEnabled())
                        LOG.warn("Cannot execute the CacheListener properly", e);
                }
        }

        @Override
        public void onGet(CacheListenerContext context, K key, HashCode<V> obj) throws Exception
        {

        }

        @Override
        public void onClearCache(CacheListenerContext context) throws Exception
        {

        }
    }

    public void onExpire(K key, V obj)
    {
        replicatedCache.removeLocal(key);
        super.onExpire(key, obj);
    }

    public void onClearCache(){
        replicatedCache.clearCache();
        super.onClearCache();
    }

    public List<ListenerContext<K, V>> getListeners() {
        return super.getListeners();
    }
}
