/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.queue.web;

import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.api.context.Context;
import org.openmrs.module.queue.api.QueueEntryService;
import org.openmrs.module.queue.api.dao.impl.QueueEntryDaoImpl;
import org.openmrs.module.queue.api.search.QueueEntryBoardCriteria;
import org.openmrs.module.webservices.rest.SimpleObject;
import org.openmrs.module.webservices.rest.web.ConversionUtil;
import org.openmrs.module.webservices.rest.web.RestConstants;
import org.openmrs.module.webservices.rest.web.v1_0.controller.BaseRestController;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Everything the Service queues board shows, one page per request and one SQL statement per page:
 * each patient's latest queue entry, shaped like the queue-entry resource's custom representation
 * the board used to request, plus the patient's active program enrollments, so the page needs no
 * per-row follow-up requests (programenrollment, previous entry, visit). Responds with
 * {@code {results, totalCount, signature}}; {@code signature} changes whenever any entry in the
 * population is added, removed or changed.
 */
@Controller
@RequestMapping(value = "/rest/" + RestConstants.VERSION_1 + "/queue-entry-board")
public class QueueEntryBoardRestController extends BaseRestController {
	
	private static final Pattern ITEMS = Pattern.compile(Pattern.quote(QueueEntryDaoImpl.ITEM_SEPARATOR));
	
	private static final Pattern FIELDS = Pattern.compile(Pattern.quote(QueueEntryDaoImpl.FIELD_SEPARATOR));
	
	@RequestMapping(method = RequestMethod.GET)
	@ResponseBody
	public SimpleObject getBoard(@RequestParam(value = "startedOnOrAfter", required = false) String startedOnOrAfter,
	        @RequestParam(value = "status", required = false) List<String> statuses,
	        @RequestParam(value = "service", required = false) String service,
	        @RequestParam(value = "location", required = false) String location,
	        @RequestParam(value = "startIndex", required = false, defaultValue = "0") int startIndex,
	        @RequestParam(value = "limit", required = false, defaultValue = ""
	                + QueueEntryBoardCriteria.DEFAULT_LIMIT) int limit) {
		QueueEntryBoardCriteria criteria = new QueueEntryBoardCriteria();
		if (StringUtils.isNotBlank(startedOnOrAfter)) {
			criteria.setStartedOnOrAfter((Date) ConversionUtil.convert(startedOnOrAfter, Date.class));
		}
		if (statuses != null) {
			criteria.setStatusUuids(statuses.stream().flatMap(s -> Arrays.stream(s.split(","))).map(String::trim)
			        .filter(StringUtils::isNotBlank).collect(Collectors.toList()));
		}
		criteria.setServiceUuid(StringUtils.trimToNull(service));
		criteria.setVisitLocationUuid(StringUtils.trimToNull(location));
		criteria.setLocale(Context.getLocale().getLanguage());
		criteria.setStartIndex(startIndex);
		criteria.setLimit(limit);
		
		List<Object[]> rows = Context.getService(QueueEntryService.class).getQueueEntryBoardRows(criteria);
		List<SimpleObject> results = new ArrayList<>(rows.size());
		for (Object[] row : rows) {
			results.add(toEntry(row));
		}
		SimpleObject response = new SimpleObject();
		response.add("results", results);
		response.add("totalCount", rows.isEmpty() ? 0 : ((Number) row(rows.get(0), "totalCount")).longValue());
		response.add("signature", rows.isEmpty() ? "0" : String.valueOf(row(rows.get(0), "signature")));
		response.add("startIndex", criteria.getStartIndex());
		response.add("limit", criteria.getLimit());
		return response;
	}
	
	private static Object row(Object[] row, String column) {
		return row[Arrays.asList(QueueEntryDaoImpl.BOARD_COLUMNS).indexOf(column)];
	}
	
	private static String str(Object[] row, String column) {
		Object value = row(row, column);
		return value == null ? null : value.toString();
	}
	
	private static Object date(Object value) {
		return value instanceof Date ? ConversionUtil.convertToRepresentation(value, null) : null;
	}
	
	private static SimpleObject ref(String uuid, String key, String value) {
		if (uuid == null) {
			return null;
		}
		SimpleObject o = new SimpleObject();
		o.add("uuid", uuid);
		o.add(key, value);
		return o;
	}
	
	private static List<String[]> items(Object value) {
		if (value == null || value.toString().isEmpty()) {
			return Collections.emptyList();
		}
		return ITEMS.splitAsStream(value.toString()).map(item -> FIELDS.split(item, -1)).collect(Collectors.toList());
	}
	
	private static SimpleObject toEntry(Object[] row) {
		SimpleObject entry = new SimpleObject();
		entry.add("uuid", str(row, "uuid"));
		entry.add("display", str(row, "patientName"));
		entry.add("queue", ref(str(row, "queueUuid"), "name", str(row, "queueName")));
		entry.add("status", ref(str(row, "statusUuid"), "display", str(row, "statusName")));
		entry.add("priority", ref(str(row, "priorityUuid"), "display", str(row, "priorityName")));
		entry.add("priorityComment", str(row, "priorityComment"));
		entry.add("sortWeight", row(row, "sortWeight"));
		entry.add("startedAt", date(row(row, "startedAt")));
		entry.add("endedAt", date(row(row, "endedAt")));
		
		SimpleObject person = new SimpleObject();
		Object birthdate = row(row, "birthdate");
		person.add("birthdate", date(birthdate));
		person.add("age", age(birthdate));
		person.add("gender", str(row, "gender"));
		List<SimpleObject> identifiers = new ArrayList<>();
		for (String[] f : items(row(row, "identifiers"))) {
			SimpleObject identifier = new SimpleObject();
			identifier.add("uuid", f[0]);
			identifier.add("identifier", f[1]);
			identifier.add("identifierType", ref(f[2], "name", f.length > 3 ? f[3] : null));
			identifiers.add(identifier);
		}
		SimpleObject patient = new SimpleObject();
		patient.add("uuid", str(row, "patientUuid"));
		patient.add("person", person);
		patient.add("identifiers", identifiers);
		entry.add("patient", patient);
		
		if (str(row, "visitUuid") != null) {
			List<SimpleObject> attributes = new ArrayList<>();
			for (String[] f : items(row(row, "visitAttributes"))) {
				SimpleObject attribute = new SimpleObject();
				attribute.add("uuid", f[0]);
				attribute.add("value", f[1]);
				SimpleObject type = new SimpleObject();
				type.add("uuid", f.length > 2 ? f[2] : null);
				attribute.add("attributeType", type);
				attributes.add(attribute);
			}
			SimpleObject visit = new SimpleObject();
			visit.add("uuid", str(row, "visitUuid"));
			visit.add("startDatetime", date(row(row, "visitStart")));
			visit.add("stopDatetime", date(row(row, "visitStop")));
			visit.add("location", ref(str(row, "visitLocationUuid"), "name", str(row, "visitLocationName")));
			visit.add("attributes", attributes);
			entry.add("visit", visit);
		} else {
			entry.add("visit", null);
		}
		
		entry.add("queueComingFrom", ref(str(row, "comingFromUuid"), "name", str(row, "comingFromName")));
		if (str(row, "previousUuid") != null) {
			SimpleObject previous = new SimpleObject();
			previous.add("uuid", str(row, "previousUuid"));
			previous.add("startedAt", date(row(row, "previousStartedAt")));
			previous.add("status", ref(str(row, "previousStatusUuid"), "display", str(row, "previousStatusName")));
			entry.add("previousQueueEntry", previous);
		} else {
			entry.add("previousQueueEntry", null);
		}
		
		// Shaped like the programenrollment resource's custom:(uuid,program:(uuid,name),dateEnrolled)
		List<SimpleObject> programs = new ArrayList<>();
		for (String[] f : items(row(row, "programs"))) {
			SimpleObject enrollment = new SimpleObject();
			enrollment.add("uuid", f[0]);
			enrollment.add("program", ref(f.length > 1 ? f[1] : null, "name", f.length > 2 ? f[2] : null));
			enrollment.add("dateEnrolled", f.length > 3 ? timestamp(f[3]) : null);
			programs.add(enrollment);
		}
		entry.add("patientPrograms", programs);
		return entry;
	}
	
	/** A date the database rendered as text ("yyyy-mm-dd hh:mm:ss[.f]"), in the REST date format */
	private static Object timestamp(String value) {
		if (StringUtils.isBlank(value)) {
			return null;
		}
		try {
			return date(java.sql.Timestamp.valueOf(value.trim()));
		}
		catch (IllegalArgumentException e) {
			return value;
		}
	}
	
	/** Whole years, as Person#getAge reports them */
	private static Integer age(Object birthdate) {
		if (!(birthdate instanceof Date)) {
			return null;
		}
		LocalDate born = new java.sql.Date(((Date) birthdate).getTime()).toLocalDate();
		return Period.between(born, LocalDate.now(ZoneId.systemDefault())).getYears();
	}
}
