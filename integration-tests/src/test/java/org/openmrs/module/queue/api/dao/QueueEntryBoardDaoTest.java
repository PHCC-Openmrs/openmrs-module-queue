/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.queue.api.dao;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import java.util.Arrays;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.Before;
import org.junit.Test;
import org.openmrs.module.queue.SpringTestConfiguration;
import org.openmrs.module.queue.api.dao.impl.QueueEntryDaoImpl;
import org.openmrs.module.queue.api.search.QueueEntryBoardCriteria;
import org.openmrs.test.BaseModuleContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(classes = SpringTestConfiguration.class, inheritLocations = false)
public class QueueEntryBoardDaoTest extends BaseModuleContextSensitiveTest {
	
	private static final List<String> DATASETS = Arrays.asList(
	    "org/openmrs/module/queue/api/dao/QueueDaoTest_locationInitialDataset.xml",
	    "org/openmrs/module/queue/api/dao/QueueEntryDaoTest_conceptsInitialDataset.xml",
	    "org/openmrs/module/queue/api/dao/QueueEntryDaoTest_patientInitialDataset.xml",
	    "org/openmrs/module/queue/api/dao/VisitQueueEntryDaoTest_visitInitialDataset.xml",
	    "org/openmrs/module/queue/api/dao/QueueDaoTest_initialDataset.xml",
	    "org/openmrs/module/queue/api/dao/QueueEntryDaoTest_initialDataset.xml");
	
	@Autowired
	@Qualifier("queueEntryDao")
	private QueueEntryDao dao;
	
	@Autowired
	@Qualifier("sessionFactory")
	private SessionFactory sessionFactory;
	
	@Before
	public void setup() {
		DATASETS.forEach(this::executeDataSet);
		sessionFactory.getCurrentSession().clear();
	}
	
	private static Object col(Object[] row, String name) {
		return row[Arrays.asList(QueueEntryDaoImpl.BOARD_COLUMNS).indexOf(name)];
	}
	
	@Test
	public void shouldReturnEachPatientsLatestEntryInOneStatement() {
		Statistics stats = sessionFactory.getStatistics();
		boolean enabled = stats.isStatisticsEnabled();
		stats.setStatisticsEnabled(true);
		stats.clear();
		
		List<Object[]> rows = dao.getQueueEntryBoardRows(new QueueEntryBoardCriteria());
		
		assertThat(stats.getPrepareStatementCount(), is(1L));
		stats.setStatisticsEnabled(enabled);
		
		// patient 100's latest is entry 3, patient 2's only entry is entry 4; voided entry 10 is skipped
		assertThat(rows, hasSize(2));
		assertThat(col(rows.get(0), "uuid"), equalTo(uuidOf(3)));
		assertThat(((Number) col(rows.get(0), "totalCount")).intValue(), is(2));
	}
	
	@Test
	public void shouldPageTheResultsButReportTheFullCount() {
		QueueEntryBoardCriteria criteria = new QueueEntryBoardCriteria();
		criteria.setLimit(1);
		criteria.setStartIndex(1);
		List<Object[]> rows = dao.getQueueEntryBoardRows(criteria);
		assertThat(rows, hasSize(1));
		assertThat(col(rows.get(0), "uuid"), equalTo(uuidOf(4)));
		assertThat(((Number) col(rows.get(0), "totalCount")).intValue(), is(2));
	}
	
	@Test
	public void shouldIncludeThePreviousEntryAndVisit() {
		QueueEntryBoardCriteria criteria = new QueueEntryBoardCriteria();
		// before entry 3 started, patient 100's latest was entry 2, which came from entry 1
		criteria.setStartedOnOrAfter(java.sql.Timestamp.valueOf("2022-02-02 00:00:00"));
		List<Object[]> rows = dao.getQueueEntryBoardRows(criteria);
		Object[] entry3 = rows.stream().filter(r -> uuidOf(3).equals(col(r, "uuid"))).findFirst().get();
		assertThat(col(entry3, "visitUuid") != null, is(true));
	}
	
	private String uuidOf(int queueEntryId) {
		return (String) sessionFactory.getCurrentSession()
		        .createNativeQuery("SELECT uuid FROM queue_entry WHERE queue_entry_id = " + queueEntryId).uniqueResult();
	}
}
