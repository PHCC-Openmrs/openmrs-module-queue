/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.queue.api.search;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import lombok.Data;

/**
 * What the Service queues board asks for: each patient's latest queue entry since a point in time
 * (normally the start of today), in the given statuses and service, at one visit location, one page
 * at a time. Everything is identified by uuid so the whole lookup can run as a single SQL
 * statement.
 */
@Data
public class QueueEntryBoardCriteria {
	
	public static final int DEFAULT_LIMIT = 10;
	
	public static final int MAX_LIMIT = 500;
	
	private Date startedOnOrAfter;
	
	/** Status concept uuids; empty means any status */
	private List<String> statusUuids = new ArrayList<>();
	
	/** Queue service concept uuid; null means any service */
	private String serviceUuid;
	
	/** Location uuid of the entry's visit; null means every location */
	private String visitLocationUuid;
	
	private String locale = "en";
	
	private int startIndex = 0;
	
	private int limit = DEFAULT_LIMIT;
	
	public void setLimit(int limit) {
		this.limit = Math.max(1, Math.min(MAX_LIMIT, limit));
	}
	
	public void setStartIndex(int startIndex) {
		this.startIndex = Math.max(0, startIndex);
	}
}
