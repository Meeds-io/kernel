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
package org.exoplatform.services.log.impl;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.apache.commons.logging.impl.SimpleLog;
import org.exoplatform.services.log.Log;
import org.slf4j.spi.LocationAwareLogger;

import junit.framework.TestCase;

public class TestLogLevelCheck extends TestCase
{
   /** Fails the test as soon as its message is built. */
   private static final Object  UNPRINTABLE = new Object()
   {
      @Override
      public String toString()
      {
         throw new AssertionError("The message of a disabled level must not be built");
      }
   };

   private static final Throwable FAILURE   = new IllegalStateException("failure");

   public void testEachLevelLogsFromItsThreshold()
   {
      int off = LocationAwareLogger.ERROR_INT + 10;
      for (int threshold : new int[] { LocationAwareLogger.TRACE_INT, LocationAwareLogger.DEBUG_INT,
         LocationAwareLogger.INFO_INT, LocationAwareLogger.WARN_INT, LocationAwareLogger.ERROR_INT, off })
      {
         List<Entry> entries = new ArrayList<>();
         Log log = locationAwareLog(threshold, entries);
         List<Integer> expected = new ArrayList<>();

         logAll(LocationAwareLogger.TRACE_INT, threshold, expected, log::trace, log::trace, log::trace);
         logAll(LocationAwareLogger.DEBUG_INT, threshold, expected, log::debug, log::debug, log::debug);
         logAll(LocationAwareLogger.INFO_INT, threshold, expected, log::info, log::info, log::info);
         logAll(LocationAwareLogger.WARN_INT, threshold, expected, log::warn, log::warn, log::warn);
         logAll(LocationAwareLogger.ERROR_INT, threshold, expected, log::error, log::error, log::error);
         logAll(LocationAwareLogger.ERROR_INT, threshold, expected, log::fatal, log::fatal, log::fatal);

         assertEquals("Threshold " + threshold, expected, entries.stream().map(Entry::level).toList());
      }
   }

   public void testEnabledLevelKeepsMessageLevelThrowableAndCaller()
   {
      List<Entry> entries = new ArrayList<>();
      Log log = locationAwareLog(LocationAwareLogger.TRACE_INT, entries);

      assertEntries(entries, LocationAwareLogger.TRACE_INT, log::trace, log::trace, log::trace);
      assertEntries(entries, LocationAwareLogger.DEBUG_INT, log::debug, log::debug, log::debug);
      assertEntries(entries, LocationAwareLogger.INFO_INT, log::info, log::info, log::info);
      assertEntries(entries, LocationAwareLogger.WARN_INT, log::warn, log::warn, log::warn);
      assertEntries(entries, LocationAwareLogger.ERROR_INT, log::error, log::error, log::error);
      assertEntries(entries, LocationAwareLogger.ERROR_INT, log::fatal, log::fatal, log::fatal);
   }

   public void testSimpleLogLogsFromItsThreshold()
   {
      String[] names = { "trace", "debug", "info", "warn", "error", "fatal" };
      int[] levels = { SimpleLog.LOG_LEVEL_TRACE, SimpleLog.LOG_LEVEL_DEBUG, SimpleLog.LOG_LEVEL_INFO,
         SimpleLog.LOG_LEVEL_WARN, SimpleLog.LOG_LEVEL_ERROR, SimpleLog.LOG_LEVEL_FATAL };
      SimpleExoLog log = new SimpleExoLog("test");
      List<Formatted> methods = List.of(log::trace, log::debug, log::info, log::warn, log::error, log::fatal);

      for (int threshold = SimpleLog.LOG_LEVEL_TRACE; threshold <= SimpleLog.LOG_LEVEL_OFF; threshold++)
      {
         log.setLevel(threshold);
         PrintStream standardError = System.err;
         ByteArrayOutputStream output = new ByteArrayOutputStream();
         System.setErr(new PrintStream(output, true));
         try
         {
            for (int i = 0; i < names.length; i++)
            {
               Object argument = levels[i] >= threshold ? "message" : UNPRINTABLE;
               methods.get(i).log(names[i] + " {}", new Object[] { argument, FAILURE });
            }
         }
         finally
         {
            System.setErr(standardError);
         }

         for (int i = 0; i < names.length; i++)
         {
            assertEquals("Threshold " + threshold + ", " + names[i],
                         levels[i] >= threshold,
                         output.toString().contains(names[i] + " message"));
         }
         assertEquals(threshold <= SimpleLog.LOG_LEVEL_FATAL, output.toString().contains(FAILURE.getMessage()));
      }
   }

   private void logAll(int level,
                       int threshold,
                       List<Integer> expected,
                       Consumer<Object> plain,
                       PlainWithThrowable withThrowable,
                       Formatted formatted)
   {
      boolean enabled = level >= threshold;
      Object argument = enabled ? "message" : UNPRINTABLE;

      plain.accept(argument);
      withThrowable.log(argument, FAILURE);
      formatted.log("{}", new Object[] { argument });

      if (enabled)
      {
         expected.addAll(List.of(level, level, level));
      }
   }

   private void assertEntries(List<Entry> entries,
                              int level,
                              Consumer<Object> plain,
                              PlainWithThrowable withThrowable,
                              Formatted formatted)
   {
      entries.clear();

      plain.accept("plain");
      withThrowable.log("thrown", FAILURE);
      formatted.log("formatted {}", "message", FAILURE);

      String caller = TestLogLevelCheck.class.getName() + ".assertEntries";
      assertEquals(3, entries.size());
      assertEquals(new Entry(level, "plain", null, caller), entries.get(0));
      assertEquals(new Entry(level, "thrown", FAILURE, caller), entries.get(1));
      assertEquals(new Entry(level, "formatted message", FAILURE, caller), entries.get(2));
   }

   /**
    * A logger enabled from the given level, recording each entry with its caller, computed as a logging backend
    * does: the first stack frame after the ones of the given class name.
    */
   private Log locationAwareLog(int threshold, List<Entry> entries)
   {
      LocationAwareLogger logger =
                                 (LocationAwareLogger) Proxy.newProxyInstance(getClass().getClassLoader(),
                                                                              new Class<?>[] { LocationAwareLogger.class },
                                                                              (proxy, method, args) -> {
                                                                                if ("log".equals(method.getName()))
                                                                                {
                                                                                   entries.add(new Entry((int) args[2],
                                                                                                         (String) args[3],
                                                                                                         (Throwable) args[args.length - 1],
                                                                                                         caller((String) args[1])));
                                                                                   return null;
                                                                                }
                                                                                return levelOf(method.getName()) >= threshold;
                                                                             });
      return new LocationAwareSLF4JExoLog(logger);
   }

   /** The level an is...Enabled method asks about. */
   private static int levelOf(String method)
   {
      return switch (method)
      {
         case "isTraceEnabled" -> LocationAwareLogger.TRACE_INT;
         case "isDebugEnabled" -> LocationAwareLogger.DEBUG_INT;
         case "isInfoEnabled" -> LocationAwareLogger.INFO_INT;
         case "isWarnEnabled" -> LocationAwareLogger.WARN_INT;
         case "isErrorEnabled" -> LocationAwareLogger.ERROR_INT;
         default -> throw new UnsupportedOperationException(method);
      };
   }

   private static String caller(String fqcn)
   {
      StackTraceElement[] stack = new Throwable().getStackTrace();
      for (int i = stack.length - 2; i >= 0; i--)
      {
         if (stack[i].getClassName().equals(fqcn))
         {
            StackTraceElement caller = stack[i + 1];
            return caller.getClassName() + "." + caller.getMethodName();
         }
      }
      return null;
   }

   private interface PlainWithThrowable
   {
      void log(Object message, Throwable throwable);
   }

   private interface Formatted
   {
      void log(String format, Object... args);
   }

   private record Entry(int level, String message, Throwable throwable, String caller)
   {
   }
}
