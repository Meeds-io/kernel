/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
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
package org.exoplatform.services.scheduler.test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.naming.InitialContext;
import javax.sql.DataSource;

import junit.framework.TestCase;

import org.exoplatform.commons.utils.IOUtil;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.services.naming.InitialContextInitializer;
import org.exoplatform.services.scheduler.BaseJob;
import org.exoplatform.services.scheduler.JobContext;
import org.exoplatform.services.scheduler.JobInfo;
import org.exoplatform.services.scheduler.JobSchedulerService;
import org.exoplatform.services.scheduler.PeriodInfo;
import org.exoplatform.services.scheduler.QueueTasks;
import org.exoplatform.services.scheduler.impl.JobSchedulerServiceImpl;
import org.exoplatform.services.scheduler.impl.QuartzSheduler;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.JobPersistenceException;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.Trigger;
import org.quartz.Trigger.TriggerState;
import org.quartz.TriggerKey;
import org.quartz.impl.SchedulerRepository;
import org.quartz.impl.jdbcjobstore.JobStoreTX;
import org.quartz.simpl.RAMJobStore;
import org.quartz.spi.OperableTrigger;

/**
 * Two nodes of a cluster registering the same job at the same time: two
 * schedulers on one JDBC job store, the second one acting between the read and
 * the write of the first one, from a hook in the job store of the first one.
 */
public class TestConcurrentJobRegistration extends TestCase {

    private static final String SCHEDULER_NAME = "ConcurrentRegistration";

    private static final String JOB_NAME = "concurrentjob";

    private static final String CRON = "0 0 5 * * ?";

    // The name of JobEnvironmentConfigListener, which sets the container of the job's thread up
    private static final String ENVIRONMENT_LISTENER = "JobContextConfigListener";

    private Connection connection;

    private Statement statement;

    private QuartzSheduler firstNode;

    private QuartzSheduler secondNode;

    private QuartzSheduler singleNode;

    private JobSchedulerService first;

    private JobSchedulerService second;

    @Override
    public void setUp() throws Exception {
        PortalContainer.getInstance().getComponentInstanceOfType(InitialContextInitializer.class);
        DataSource dataSource = (DataSource) new InitialContext().lookup("jdbcjcr");
        connection = dataSource.getConnection();
        connection.setAutoCommit(true);
        statement = connection.createStatement();
        String scripts = IOUtil.getStreamContentAsString(getClass().getResourceAsStream("/quartz_hsqldb.sql"));
        for (String query : scripts.split(";")) {
            statement.executeUpdate(query);
        }
        HookedJobStore.reset();

        firstNode = clusterNode();
        // Quartz hands out the scheduler bound to a name: unbound, the second node gets its own one on the same store
        SchedulerRepository.getInstance().remove(SCHEDULER_NAME);
        secondNode = clusterNode();
        assertNotSame(firstNode.getQuartzSheduler(), secondNode.getQuartzSheduler());
        first = new JobSchedulerServiceImpl(firstNode, new QueueTasks());
        second = new JobSchedulerServiceImpl(secondNode, new QueueTasks());
    }

    @Override
    protected void tearDown() throws Exception {
        HookedJobStore.reset();
        for (QuartzSheduler node : new QuartzSheduler[] { firstNode, secondNode, singleNode }) {
            if (node != null) {
                node.getQuartzSheduler().shutdown();
            }
        }
        statement.close();
        connection.close();
    }

    public void testTwoNodesRegisteringTheSameNewCronJobBothRegisterIt() throws Exception {
        HookedJobStore.beforeNextStore(() -> {
            second.addCronJob(job(AJob.class), CRON);
            second.pauseJob(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP);
        });

        first.addCronJob(job(AJob.class), CRON);

        // The job the second node stored is left as it is, its trigger keeping its state
        assertEquals(1, first.getAllJobs().size());
        assertEquals(1, triggers().length);
        assertEquals(TriggerState.PAUSED, first.getTriggerState(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP));
    }

    public void testTwoNodesRegisteringTheSameNewPeriodJobBothRegisterIt() throws Exception {
        Date secondStart = new Date(System.currentTimeMillis() + 2000000);
        HookedJobStore.beforeNextStore(() -> second.addPeriodJob(job(AJob.class), period(secondStart, 3600000)));

        first.addPeriodJob(job(AJob.class), period(new Date(System.currentTimeMillis() + 1000000), 3600000));

        // The fire times of the job the second node stored are not reset
        assertEquals(1, first.getAllJobs().size());
        assertEquals(1, triggers().length);
        assertEquals(secondStart, triggers()[0].getStartTime());
    }

    public void testTwoNodesReplacingAChangedJobBothRegisterIt() throws Exception {
        second.addCronJob(job(AJob.class), CRON);
        HookedJobStore.beforeNextStore(() -> second.addCronJob(job(NewJob.class), CRON));

        first.addCronJob(job(NewJob.class), CRON);

        assertStoredJob(NewJob.class);
    }

    public void testARefusalByAnOlderDefinitionReplacesIt() throws Exception {
        HookedJobStore.beforeNextStore(() -> second.addCronJob(job(AJob.class), CRON));

        first.addCronJob(job(NewJob.class), CRON);

        assertStoredJob(NewJob.class);
    }

    public void testARefusalByAnotherCronReschedulesTheTrigger() throws Exception {
        HookedJobStore.beforeNextStore(() -> second.addCronJob(job(AJob.class), "0 0 6 * * ?"));

        first.addCronJob(job(AJob.class), CRON);

        assertStoredJob(AJob.class);
        assertEquals(CRON, ((CronTrigger) triggers()[0]).getCronExpression());
    }

    public void testANodeReplacingAJobAnotherNodeIsDeletingRegistersIt() throws Exception {
        second.addCronJob(job(AJob.class), CRON);
        // The second node's own replacement deletes the old job between the read and the delete of the first one
        HookedJobStore.beforeNextDelete(() -> second.removeJob(job(AJob.class)));

        first.addCronJob(job(NewJob.class), CRON);

        assertStoredJob(NewJob.class);
    }

    public void testANodeDeletingAJobOfAMissingClassAnotherNodeIsDeletingRegistersIt() throws Exception {
        second.addCronJob(job(AJob.class), CRON);
        assertEquals(1,
                     statement.executeUpdate("update QRTZ_JOB_DETAILS set JOB_CLASS_NAME='org.exoplatform.NotFoundJob'"
                         + " where JOB_NAME='" + JOB_NAME + "'"));
        HookedJobStore.beforeNextDelete(() -> second.removeJob(job(AJob.class)));

        first.addCronJob(job(NewJob.class), CRON);

        assertStoredJob(NewJob.class);
    }

    public void testTwoNodesStartingWithAJobRemovedFromTheConfigurationBothHoldTheEnvironmentListener() throws Exception {
        // A job a plugin of a previous release declared, that no plugin declares any more
        second.addCronJob(new JobInfo(JOB_NAME, "removed", AJob.class), CRON);
        JobSchedulerServiceImpl firstStarting = new JobSchedulerServiceImpl(firstNode, new QueueTasks());
        JobSchedulerServiceImpl secondStarting = new JobSchedulerServiceImpl(secondNode, new QueueTasks());
        // The second node starts between the read and the delete of the first one
        HookedJobStore.beforeNextDelete(secondStarting::start);

        firstStarting.start();

        assertEquals(0, first.getAllJobs().size());
        assertNotNull(firstStarting.getGlobalJobListener(ENVIRONMENT_LISTENER));
        assertNotNull(secondStarting.getGlobalJobListener(ENVIRONMENT_LISTENER));
    }

    public void testAFailedDeletionAtStartStopsNeitherTheListenerNorTheNextDeletion() throws Exception {
        second.addCronJob(new JobInfo(JOB_NAME, "removed", AJob.class), CRON);
        second.addCronJob(new JobInfo("nextjob", "removed", AJob.class), CRON);
        JobSchedulerServiceImpl starting = new JobSchedulerServiceImpl(firstNode, new QueueTasks());
        AtomicReference<Object> listenerAtTheDeletion = new AtomicReference<>();
        HookedJobStore.beforeNextDelete(() -> {
            listenerAtTheDeletion.set(starting.getGlobalJobListener(ENVIRONMENT_LISTENER));
            throw new JobPersistenceException("The database is down");
        });

        starting.start();

        // Set before any deletion, whatever it does, and the job after the failed one is deleted
        assertNotNull(listenerAtTheDeletion.get());
        assertNotNull(starting.getGlobalJobListener(ENVIRONMENT_LISTENER));
        assertEquals(1, first.getAllJobs().size());
    }

    public void testRemovingAJobAnswersWhetherTheStoreHeldIt() throws Exception {
        first.addCronJob(job(AJob.class), CRON);

        assertTrue(first.removeJob(job(AJob.class)));
        assertFalse(first.removeJob(job(AJob.class)));

        // A job another node removes meanwhile is no failure
        first.addCronJob(job(AJob.class), CRON);
        HookedJobStore.beforeNextDelete(() -> second.removeJob(job(AJob.class)));

        assertFalse(first.removeJob(job(AJob.class)));
        assertEquals(0, first.getAllJobs().size());
    }

    public void testAJobRegisteredTwiceByOneNodeIsLeftAsStored() throws Exception {
        first.addCronJob(job(AJob.class), CRON);
        first.pauseJob(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP);

        first.addCronJob(job(AJob.class), CRON);

        assertEquals(1, first.getAllJobs().size());
        assertEquals(TriggerState.PAUSED, first.getTriggerState(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP));
    }

    public void testAJobRegisteredTwiceOnAStoreThatKeepsNothingIsStillRefused() throws Exception {
        singleNode = node("SingleNodeRegistration", CountingRAMJobStore.class.getName());
        JobSchedulerService single = new JobSchedulerServiceImpl(singleNode, new QueueTasks());
        single.addCronJob(job(AJob.class), CRON);
        CountingRAMJobStore.STORES.set(0);

        try {
            single.addCronJob(job(AJob.class), CRON);
            fail("The second registration of one job on a RAM store is refused");
        } catch (ObjectAlreadyExistsException e) {
            assertEquals(1, CountingRAMJobStore.STORES.get());
            assertEquals(1, single.getAllJobs().size());
        }
    }

    public void testAnotherFailureOfTheStoreGoesOutUnchanged() throws Exception {
        JobPersistenceException failure = new JobPersistenceException("The database is down");
        HookedJobStore.beforeNextStore(() -> {
            throw failure;
        });

        try {
            first.addCronJob(job(AJob.class), CRON);
            fail("The failure of the store goes out");
        } catch (JobPersistenceException e) {
            assertSame(failure, e);
        }
        assertEquals(0, first.getAllJobs().size());
    }

    public void testASecondRefusalGoesOut() throws Exception {
        AtomicInteger refusals = new AtomicInteger();
        HookedJobStore.Step refuse = new HookedJobStore.Step() {
            @Override
            public void run() throws Exception {
                if (refusals.incrementAndGet() < 10) {
                    HookedJobStore.beforeNextStore(this);
                    throw new ObjectAlreadyExistsException("Refused");
                }
            }
        };
        HookedJobStore.beforeNextStore(refuse);

        try {
            first.addCronJob(job(AJob.class), CRON);
            fail("The second refusal goes out");
        } catch (ObjectAlreadyExistsException e) {
            assertEquals(2, refusals.get());
        }
    }

    private void assertStoredJob(Class<? extends org.quartz.Job> jobClass) throws Exception {
        List<JobDetail> jobs = first.getAllJobs();
        assertEquals(1, jobs.size());
        assertEquals(jobClass, jobs.get(0).getJobClass());
        assertEquals(1, triggers().length);
        try (ResultSet rows = statement.executeQuery("select count(*) from QRTZ_CRON_TRIGGERS")) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
        }
    }

    private Trigger[] triggers() throws Exception {
        return first.getTriggersOfJob(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP);
    }

    private static JobInfo job(Class<? extends org.quartz.Job> jobClass) {
        return new JobInfo(JOB_NAME, JobSchedulerService.RUNTIME_JOB_GROUP, jobClass);
    }

    private static PeriodInfo period(Date start, long interval) {
        return new PeriodInfo(start, null, 0, interval);
    }

    private static QuartzSheduler clusterNode() throws Exception {
        return node(SCHEDULER_NAME,
                    HookedJobStore.class.getName(),
                    "org.quartz.jobStore.driverDelegateClass",
                    "org.quartz.impl.jdbcjobstore.StdJDBCDelegate",
                    "org.quartz.jobStore.dataSource",
                    "quartzDS",
                    "org.quartz.jobStore.tablePrefix",
                    "QRTZ_",
                    "org.quartz.jobStore.useProperties",
                    "true",
                    "org.quartz.jobStore.isClustered",
                    "true",
                    "org.quartz.dataSource.quartzDS.jndiURL",
                    "jdbcjcr");
    }

    private static QuartzSheduler node(String name, String jobStore, String... properties) throws Exception {
        InitParams params = new InitParams();
        addParam(params, "org.quartz.scheduler.instanceName", name);
        addParam(params, "org.quartz.scheduler.instanceId", "AUTO");
        addParam(params, "org.quartz.threadPool.threadCount", "1");
        addParam(params, "org.quartz.jobStore.class", jobStore);
        for (int i = 0; i < properties.length; i += 2) {
            addParam(params, properties[i], properties[i + 1]);
        }
        // Left in standby: the container is started, so no job of these schedulers ever fires
        return new QuartzSheduler(PortalContainer.getInstance().getContext(), params);
    }

    private static void addParam(InitParams params, String name, String value) {
        ValueParam param = new ValueParam();
        param.setName(name);
        param.setValue(value);
        params.addParameter(param);
    }

    public static class NewJob extends BaseJob {
        @Override
        public void execute(JobContext context) {
            // Never run: the schedulers of this test stay in standby
        }
    }

    /**
     * The job store that keeps nothing, counting the jobs it is asked to store
     */
    public static class CountingRAMJobStore extends RAMJobStore {

        private static final AtomicInteger STORES = new AtomicInteger();

        @Override
        public void storeJobAndTrigger(JobDetail newJob, OperableTrigger newTrigger) throws JobPersistenceException {
            STORES.incrementAndGet();
            super.storeJobAndTrigger(newJob, newTrigger);
        }
    }

    /**
     * The JDBC job store, running what another node does right before this one
     * stores or deletes, once
     */
    public static class HookedJobStore extends JobStoreTX {

        private static final AtomicReference<Step> BEFORE_STORE  = new AtomicReference<>();

        private static final AtomicReference<Step> BEFORE_DELETE = new AtomicReference<>();

        interface Step {
            void run() throws Exception;
        }

        static void beforeNextStore(Step step) {
            BEFORE_STORE.set(step);
        }

        static void beforeNextDelete(Step step) {
            BEFORE_DELETE.set(step);
        }

        static void reset() {
            BEFORE_STORE.set(null);
            BEFORE_DELETE.set(null);
        }

        @Override
        public void storeJobAndTrigger(JobDetail newJob, OperableTrigger newTrigger) throws JobPersistenceException {
            run(BEFORE_STORE);
            super.storeJobAndTrigger(newJob, newTrigger);
        }

        @Override
        public void storeJobsAndTriggers(Map<JobDetail, Set<? extends Trigger>> triggersAndJobs, boolean replace)
                throws JobPersistenceException {
            run(BEFORE_STORE);
            super.storeJobsAndTriggers(triggersAndJobs, replace);
        }

        @Override
        public boolean removeTrigger(TriggerKey triggerKey) throws JobPersistenceException {
            run(BEFORE_DELETE);
            return super.removeTrigger(triggerKey);
        }

        @Override
        public boolean removeJobs(List<JobKey> jobKeys) throws JobPersistenceException {
            run(BEFORE_DELETE);
            return super.removeJobs(jobKeys);
        }

        private static void run(AtomicReference<Step> hook) throws JobPersistenceException {
            Step step = hook.getAndSet(null);
            if (step == null) {
                return;
            }
            try {
                step.run();
            } catch (JobPersistenceException e) {
                throw e;
            } catch (Exception e) {
                throw new JobPersistenceException("The other node failed", e);
            }
        }
    }
}
