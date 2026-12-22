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

import javax.validation.constraints.NotNull;

import java.util.Collection;
import java.util.Date;
import java.util.List;

import org.openmrs.Patient;
import org.openmrs.module.queue.api.search.QueueEntryBoardCriteria;
import org.openmrs.module.queue.api.search.QueueEntrySearchCriteria;
import org.openmrs.module.queue.model.Queue;
import org.openmrs.module.queue.model.QueueEntry;

public interface QueueEntryDao extends BaseQueueDao<QueueEntry> {
	
	/**
	 * @return {@link List} of queue entries that match the given %{@link QueueEntrySearchCriteria}
	 */
	List<QueueEntry> getQueueEntries(@NotNull QueueEntrySearchCriteria searchCriteria);
	
	/**
	 * @return {@link Long} of the number of queue entries that match the given
	 *         %{@link QueueEntrySearchCriteria}
	 */
	Long getCountOfQueueEntries(@NotNull QueueEntrySearchCriteria searchCriteria);
	
	List<QueueEntry> getOverlappingQueueEntries(@NotNull QueueEntrySearchCriteria searchCriteria);
	
	/**
	 * @return the non-voided queue entries of any of the given patients, in any of the given queues,
	 *         that ended at any of the given times - in one query, so the previous entries of a whole
	 *         page of queue entries can be resolved at once. Empty if any of the collections is empty.
	 */
	List<QueueEntry> getQueueEntriesEndedAt(@NotNull Collection<Patient> patients, @NotNull Collection<Queue> queues,
	        @NotNull Collection<Date> endedAts);
	
	/**
	 * Flushes the current session to ensure pending changes are persisted to the database.
	 */
	void flushSession();
	
	/**
	 * Updates the queue entry only if it hasn't been modified since it was loaded. This provides
	 * optimistic locking to prevent concurrent modifications.
	 *
	 * @param queueEntry the queue entry to update
	 * @param expectedDateChanged the dateChanged value that was present when the entry was loaded
	 * @return true if the update succeeded, false if the entry was modified by another transaction
	 */
	boolean updateIfUnmodified(QueueEntry queueEntry, Date expectedDateChanged);
	
	/**
	 * One page of the Service queues board, read with a single native SQL statement: each row holds
	 * every field the board shows for one queue entry, its patient's identifiers, its visit's
	 * attributes, its previous entry and its patient's active program enrollments, plus the total row
	 * count and a change signature. See {@code QueueEntryDaoImpl#BOARD_COLUMNS} for the order.
	 */
	List<Object[]> getQueueEntryBoardRows(QueueEntryBoardCriteria criteria);
}
