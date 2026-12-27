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
package org.exoplatform.container;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * This class is used to merge different {@link ClassLoader} to create one single one.
 * This ClassLoader is used only for the resources the class will be loaded from the 
 * ContextClassLoader. For each resources, it will always consider that the {@link ClassLoader}
 * with the highest priority has always right, in other words for example in the method
 * getResource, it will try to get the resource in the {@link ClassLoader} of the highest
 * priority, if it cans not find it, it will try the {@link ClassLoader} with the second highest
 * priority and so on. The priority of the {@link ClassLoader} is the order given in the 
 * constructor, the last {@link ClassLoader} is the one with the highest priority.
 * The {@link ClassLoader}s of the web applications share one parent, which holds the libraries
 * of the server: a parent is searched once per resource, by the first of its children.
 * 
 * Created by The eXo Platform SAS
 * Author : Nicolas Filotto
 *          nicolas.filotto@exoplatform.com
 * 18 sept. 2009  
 */
class UnifiedClassLoader extends ClassLoader
{

   /**
    * The list of all the {@link ClassLoader} to merge together
    */
   private final ClassLoader[] cls;

   /**
    * The list of resources URL mapped by name.
    */
   private Map resourcesCache = new ConcurrentHashMap<String,Set<URL>>();

   /**
    * @param cls the list of all the {@link ClassLoader} to merge ordered by priority. The last 
    * {@link ClassLoader} has highest priority. 
    */
   UnifiedClassLoader(ClassLoader... cls)
   {
      super(Thread.currentThread().getContextClassLoader());

      if (cls == null || cls.length == 0)
      {
         throw new IllegalArgumentException("The array of ClassLoader cannot be empty");
      }
      this.cls = cls;
   }

   /**
    * Allows to override the list of {@link ClassLoader} if it is a dynamic list
    * @return the list of the {@link ClassLoader} to merge
    */
   protected ClassLoader[] getClassLoaders()
   {
      return cls;
   }

   /**
    * {@inheritDoc}
    */
   @Override
   public URL getResource(String name)
   {
      final ClassLoader[] cls = getClassLoaders();
      final Set<ClassLoader> searchedParents = newSearchedParents();
      for (int i = cls.length - 1; i >= 0; i--)
      {
         final ClassLoader cl = cls[i];
         // The parent already searched doesn't hold the resource, else the search had ended
         URL url = isParentSearched(cl, searchedParents) ? ((URLClassLoader)cl).findResource(name) : cl.getResource(name);
         if (url != null)
         {
            return url;
         }
      }
      return null;
   }

   /**
    * {@inheritDoc}
    */
   @Override
   public Enumeration<URL> getResources(String name) throws IOException
   {
      final ClassLoader[] cls = getClassLoaders();
      final Set<URL> urls = new LinkedHashSet<URL>();
      if(name != null && resourcesCache.get(name) != null)
      {
         urls.addAll((Set<URL>) resourcesCache.get(name));
      }
      else
      {
         final Set<ClassLoader> searchedParents = newSearchedParents();
         for (int i = 0, length = cls.length; i < length; i++)
         {
            final ClassLoader cl = cls[i];
            // The resources of the parent already searched are in the result
            Enumeration<URL> eUrls =
               isParentSearched(cl, searchedParents) ? ((URLClassLoader)cl).findResources(name) : cl.getResources(name);
            if (eUrls != null && eUrls.hasMoreElements())
            {
               // Prevent duplicates
               urls.addAll(Collections.list(eUrls));
            }
         }
         if(name != null)
         {
            resourcesCache.put(name, urls);
         }
      }
      return Collections.enumeration(urls);
   }

   private static Set<ClassLoader> newSearchedParents()
   {
      return Collections.newSetFromMap(new IdentityHashMap<>());
   }

   /**
    * Tells whether the parent of a {@link ClassLoader} was already searched through another one,
    * and records it otherwise. Only an {@link URLClassLoader}, which the {@link ClassLoader} of a
    * web application is, can be asked for its own resources: any other one is always asked with
    * its parent.
    * @param cl the {@link ClassLoader} about to be asked
    * @param searchedParents the parents already searched for the same resource
    * @return <code>true</code> if the own resources of the {@link ClassLoader} are the only ones
    * left to search
    */
   private static boolean isParentSearched(ClassLoader cl, Set<ClassLoader> searchedParents)
   {
      return cl instanceof URLClassLoader && !searchedParents.add(cl.getParent());
   }

   static protected UnifiedClassLoader createUnifiedClassLoaderInPrivilegedMode(final ClassLoader... cls)
   {
      return new UnifiedClassLoader(cls);
   }
}
