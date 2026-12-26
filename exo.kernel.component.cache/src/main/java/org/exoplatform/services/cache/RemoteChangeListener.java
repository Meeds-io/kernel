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
package org.exoplatform.services.cache;

import java.io.Serializable;

/**
 * Told of each change another server of the cluster makes to a cache, whether this server holds the key or not, before
 * the change applies here: a value being loaded meanwhile, which only this server knows of, can then be forgotten.
 * Only the asynchronously invalidated cache calls it: the other ones call nothing, those told of the changes of the
 * other servers included. A change of this server is announced too when the cluster sends it back without its value.
 *
 * @see ExoCache#addRemoteChangeListener(RemoteChangeListener)
 */
public interface RemoteChangeListener<K extends Serializable>
{

   /**
    * Another server changes or removes the entry of a key.
    *
    * @param key the key of the entry
    */
   void onRemoteChange(K key);

   /**
    * Another server clears the cache, or removes entries this server may not hold.
    */
   void onRemoteClear();
}
