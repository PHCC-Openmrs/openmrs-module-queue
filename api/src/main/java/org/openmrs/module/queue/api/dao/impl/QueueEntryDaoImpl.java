/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.queue.api.dao.impl;

import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.CriteriaQuery;
import javax.persistence.criteria.Predicate;
import javax.persistence.criteria.Root;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.function.BiFunction;

import org.hibernate.Criteria;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.criterion.Criterion;
import org.hibernate.criterion.DetachedCriteria;
import org.hibernate.criterion.Order;
import org.hibernate.criterion.Projections;
import org.hibernate.criterion.Restrictions;
import org.hibernate.criterion.Subqueries;
import org.hibernate.query.NativeQuery;
import org.openmrs.Patient;
import org.openmrs.module.queue.api.dao.QueueEntryDao;
import org.openmrs.module.queue.api.search.QueueEntryBoardCriteria;
import org.openmrs.module.queue.api.search.QueueEntrySearchCriteria;
import org.openmrs.module.queue.model.Queue;
import org.openmrs.module.queue.model.QueueEntry;
import org.springframework.beans.factory.annotation.Qualifier;

@SuppressWarnings("unchecked")
public class QueueEntryDaoImpl extends AbstractBaseQueueDaoImpl<QueueEntry> implements QueueEntryDao {
	
	public QueueEntryDaoImpl(@Qualifier("sessionFactory") SessionFactory sessionFactory) {
		super(sessionFactory);
	}
	
	@Override
	public List<QueueEntry> getQueueEntries(QueueEntrySearchCriteria searchCriteria) {
		Criteria c = createCriteriaFromSearchCriteria(searchCriteria);
		c.addOrder(Order.desc("qe.sortWeight"));
		c.addOrder(Order.asc("qe.startedAt"));
		c.addOrder(Order.asc("qe.dateCreated"));
		c.addOrder(Order.asc("qe.queueEntryId"));
		return c.list();
	}
	
	@Override
	public Long getCountOfQueueEntries(QueueEntrySearchCriteria searchCriteria) {
		Criteria criteria = createCriteriaFromSearchCriteria(searchCriteria);
		criteria.setProjection(Projections.rowCount());
		return (Long) criteria.uniqueResult();
	}
	
	@Override
	public List<QueueEntry> getOverlappingQueueEntries(QueueEntrySearchCriteria searchCriteria) {
		Session session = getSessionFactory().getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<QueueEntry> query = cb.createQuery(QueueEntry.class);
		Root<QueueEntry> root = query.from(QueueEntry.class);
		List<Predicate> predicates = new ArrayList<>();
		
		predicates.add(cb.equal(root.get("voided"), false));
		
		Collection<Queue> queues = searchCriteria.getQueues();
		if (queues != null) {
			if (queues.isEmpty()) {
				predicates.add(root.get("queue").isNull());
			} else {
				predicates.add(root.get("queue").in(searchCriteria.getQueues()));
			}
		}
		
		Patient patient = searchCriteria.getPatient();
		if (patient != null) {
			predicates.add(cb.equal(root.get("patient"), patient));
		}
		
		Date startedAt = searchCriteria.getStartedOn();
		if (startedAt != null) {
			// any queue entries that have either not ended or end after this queue entry starts
			predicates.add(cb.or(root.get("endedAt").isNull(), cb.greaterThan(root.get("endedAt"), startedAt)));
		}
		
		Date endedAt = searchCriteria.getEndedOn();
		if (endedAt != null) {
			// any queue entries that started before this queue entry ends
			predicates.add(cb.lessThan(root.get("startedAt"), endedAt));
		}
		
		query.where(cb.and(predicates.toArray(new Predicate[0])));
		
		return session.createQuery(query).list();
	}
	
	@Override
	public List<QueueEntry> getQueueEntriesEndedAt(Collection<Patient> patients, Collection<Queue> queues,
	        Collection<Date> endedAts) {
		if (patients.isEmpty() || queues.isEmpty() || endedAts.isEmpty()) {
			return new ArrayList<>();
		}
		Criteria c = getCurrentSession().createCriteria(QueueEntry.class, "qe");
		c.add(Restrictions.eq("qe.voided", false));
		c.add(Restrictions.in("qe.patient", patients));
		c.add(Restrictions.in("qe.queue", queues));
		c.add(Restrictions.in("qe.endedAt", endedAts));
		return c.list();
	}
	
	@Override
	public void flushSession() {
		getSessionFactory().getCurrentSession().flush();
	}
	
	@Override
	public boolean updateIfUnmodified(QueueEntry queueEntry, Date expectedDateChanged) {
		Session session = getSessionFactory().getCurrentSession();
		
		// This path issues a direct JPQL UPDATE and bypasses QueueEntryValidator; enforce the
		// strict-positive-duration invariant here so the DB never ends up with ended_at <= started_at.
		Date endedAt = queueEntry.getEndedAt();
		Date startedAt = queueEntry.getStartedAt();
		if (endedAt != null && startedAt != null && !endedAt.after(startedAt)) {
			throw new IllegalArgumentException(
			        "Queue entry endedAt (" + endedAt + ") must be after startedAt (" + startedAt + ")");
		}
		
		// Evict the entity to prevent Hibernate from auto-flushing changes
		session.evict(queueEntry);
		
		// Build conditional update query - only succeeds if dateChanged matches expected value
		StringBuilder jpql = new StringBuilder();
		jpql.append("UPDATE QueueEntry qe SET ");
		jpql.append("qe.endedAt = :endedAt ");
		jpql.append("WHERE qe.queueEntryId = :id ");
		
		if (expectedDateChanged == null) {
			jpql.append("AND qe.dateChanged IS NULL");
		} else {
			jpql.append("AND qe.dateChanged = :expectedDateChanged");
		}
		
		javax.persistence.Query query = session.createQuery(jpql.toString());
		query.setParameter("endedAt", endedAt);
		query.setParameter("id", queueEntry.getQueueEntryId());
		if (expectedDateChanged != null) {
			query.setParameter("expectedDateChanged", expectedDateChanged);
		}
		
		int rowsUpdated = query.executeUpdate();
		return rowsUpdated > 0;
	}
	
	/** Separates the fields of one item in a concatenated list column */
	public static final String FIELD_SEPARATOR = "\u001f";
	
	/** Separates the items of a concatenated list column */
	public static final String ITEM_SEPARATOR = "\u001e";
	
	/**
	 * Columns of {@link #getQueueEntryBoardRows}, in order. List columns (identifiers, attributes,
	 * programs) are items joined by {@link #ITEM_SEPARATOR}, fields by {@link #FIELD_SEPARATOR}.
	 */
	public static final String[] BOARD_COLUMNS = { "uuid", "patientName", "queueUuid", "queueName", "statusUuid",
	        "statusName", "priorityUuid", "priorityName", "priorityComment", "sortWeight", "startedAt", "endedAt",
	        "patientUuid", "birthdate", "gender", "identifiers", "visitUuid", "visitStart", "visitStop", "visitLocationUuid",
	        "visitLocationName", "visitAttributes", "comingFromUuid", "comingFromName", "previousUuid", "previousStartedAt",
	        "previousStatusUuid", "previousStatusName", "programs", "totalCount", "signature" };
	
	private static String conceptName(String conceptIdColumn) {
		return "(SELECT cn.name FROM concept_name cn WHERE cn.concept_id = " + conceptIdColumn
		        + " AND cn.voided = 0 AND cn.locale IN (:locale, 'en') ORDER BY cn.locale = :locale DESC,"
		        + " cn.locale_preferred DESC, cn.concept_name_type = 'FULLY_SPECIFIED' DESC LIMIT 1)";
	}
	
	/** The board's population filter, against the given queue entry and queue aliases */
	private static String boardFilter(QueueEntryBoardCriteria criteria, String qe, String q) {
		StringBuilder sql = new StringBuilder(qe + ".voided = 0");
		if (criteria.getStartedOnOrAfter() != null) {
			sql.append(" AND ").append(qe).append(".started_at >= :startedOnOrAfter");
		}
		if (!criteria.getStatusUuids().isEmpty()) {
			sql.append(" AND ").append(qe)
			        .append(".status IN (SELECT concept_id FROM concept WHERE uuid IN (:statusUuids))");
		}
		if (criteria.getServiceUuid() != null) {
			sql.append(" AND ").append(q).append(".service = (SELECT concept_id FROM concept WHERE uuid = :serviceUuid)");
		}
		return sql.toString();
	}
	
	@Override
	public List<Object[]> getQueueEntryBoardRows(QueueEntryBoardCriteria criteria) {
		String fs = "'" + FIELD_SEPARATOR + "'";
		String is = "'" + ITEM_SEPARATOR + "'";
		String page = "SELECT qe.*, q.uuid AS queue_uuid, q.name AS queue_name," + " COUNT(*) OVER () AS total_count,"
		        + " MAX(COALESCE(qe.date_changed, qe.date_created)) OVER () AS last_changed"
		        + " FROM queue_entry qe JOIN queue q ON q.queue_id = qe.queue_id"
		        + " LEFT JOIN visit pv ON pv.visit_id = qe.visit_id" + " WHERE " + boardFilter(criteria, "qe", "q")
				// Keep only the patient's latest entry in this population (ties broken by id), as the
				// latestPerPatient search does. The location filter is applied after, like the client did.
		        + " AND NOT EXISTS (SELECT 1 FROM queue_entry later JOIN queue lq ON lq.queue_id = later.queue_id"
		        + " WHERE later.patient_id = qe.patient_id AND " + boardFilter(criteria, "later", "lq")
		        + " AND (later.started_at > qe.started_at OR (later.started_at = qe.started_at"
		        + " AND later.queue_entry_id > qe.queue_entry_id)))"
		        + (criteria.getVisitLocationUuid() != null
		                ? " AND pv.location_id = (SELECT location_id FROM location WHERE uuid = :visitLocationUuid)"
		                : "")
		        + " ORDER BY qe.sort_weight DESC, qe.started_at, qe.date_created, qe.queue_entry_id"
		        + " LIMIT :limit OFFSET :startIndex";
				
		String[] select = { "e.uuid",
		        "(SELECT CONCAT_WS(' ', pn.given_name, pn.middle_name, pn.family_name) FROM person_name pn"
		                + " WHERE pn.person_id = e.patient_id AND pn.voided = 0 ORDER BY pn.preferred DESC, pn.person_name_id LIMIT 1)",
		        "e.queue_uuid", "e.queue_name", "st.uuid", conceptName("e.status"), "pr.uuid", conceptName("e.priority"),
		        "e.priority_comment", "e.sort_weight", "e.started_at", "e.ended_at", "per.uuid", "per.birthdate",
		        "per.gender",
		        "(SELECT GROUP_CONCAT(CONCAT_WS(" + fs + ", pi.uuid, pi.identifier, pit.uuid, pit.name)"
		                + " ORDER BY pi.preferred DESC, pi.patient_identifier_id SEPARATOR " + is + ")"
		                + " FROM patient_identifier pi JOIN patient_identifier_type pit"
		                + " ON pit.patient_identifier_type_id = pi.identifier_type"
		                + " WHERE pi.patient_id = e.patient_id AND pi.voided = 0)",
		        "v.uuid", "v.date_started", "v.date_stopped", "vl.uuid", "vl.name",
		        "(SELECT GROUP_CONCAT(CONCAT_WS(" + fs + ", va.uuid, va.value_reference, vat.uuid) SEPARATOR " + is + ")"
		                + " FROM visit_attribute va JOIN visit_attribute_type vat"
		                + " ON vat.visit_attribute_type_id = va.attribute_type_id"
		                + " WHERE va.visit_id = e.visit_id AND va.voided = 0)",
		        "cf.uuid", "cf.name", "prev.uuid", "prev.started_at", "pst.uuid", conceptName("prev.status"),
		        "(SELECT GROUP_CONCAT(DISTINCT CONCAT_WS(" + fs + ", pp.uuid, prg.uuid, prg.name,"
		                + " COALESCE(CAST(pp.date_enrolled AS CHAR(30)), '')) SEPARATOR " + is + ")"
		                + " FROM patient_program pp JOIN program prg ON prg.program_id = pp.program_id"
		                + " WHERE pp.patient_id = e.patient_id AND pp.voided = 0 AND pp.date_completed IS NULL)",
		        "e.total_count", "CONCAT(e.total_count, '-', COALESCE(CAST(e.last_changed AS CHAR(30)), '0'))" };
		StringBuilder columns = new StringBuilder();
		for (int i = 0; i < select.length; i++) {
			columns.append(i == 0 ? "" : ", ").append(select[i]).append(" AS ").append(BOARD_COLUMNS[i]);
		}
		String sql = "SELECT " + columns + " FROM (" + page + ") e" + " JOIN person per ON per.person_id = e.patient_id"
		        + " JOIN concept st ON st.concept_id = e.status" + " LEFT JOIN concept pr ON pr.concept_id = e.priority"
		        + " LEFT JOIN visit v ON v.visit_id = e.visit_id"
		        + " LEFT JOIN location vl ON vl.location_id = v.location_id"
		        + " LEFT JOIN queue cf ON cf.queue_id = e.queue_coming_from"
				// The previous entry, as QueueEntryService#getPreviousQueueEntry defines it: same patient
				// and visit, in the queue this entry came from, ended when this one started.
		        + " LEFT JOIN queue_entry prev ON prev.queue_entry_id = (SELECT MIN(p.queue_entry_id) FROM queue_entry p"
		        + "  WHERE e.queue_coming_from IS NOT NULL AND p.patient_id = e.patient_id"
		        + "  AND (p.visit_id = e.visit_id OR (p.visit_id IS NULL AND e.visit_id IS NULL)) AND p.queue_id = e.queue_coming_from"
		        + "  AND p.ended_at = e.started_at AND p.voided = 0)"
		        + " LEFT JOIN concept pst ON pst.concept_id = prev.status"
		        + " ORDER BY e.sort_weight DESC, e.started_at, e.date_created, e.queue_entry_id";
				
		NativeQuery<Object[]> query = getCurrentSession().createNativeQuery(sql);
		if (criteria.getStartedOnOrAfter() != null) {
			query.setParameter("startedOnOrAfter", criteria.getStartedOnOrAfter());
		}
		if (!criteria.getStatusUuids().isEmpty()) {
			query.setParameterList("statusUuids", criteria.getStatusUuids());
		}
		if (criteria.getServiceUuid() != null) {
			query.setParameter("serviceUuid", criteria.getServiceUuid());
		}
		if (criteria.getVisitLocationUuid() != null) {
			query.setParameter("visitLocationUuid", criteria.getVisitLocationUuid());
		}
		query.setParameter("locale", criteria.getLocale());
		query.setParameter("limit", criteria.getLimit());
		query.setParameter("startIndex", criteria.getStartIndex());
		return query.list();
	}
	
	/**
	 * Convert the given {@link QueueEntrySearchCriteria} into ORM criteria
	 */
	private Criteria createCriteriaFromSearchCriteria(QueueEntrySearchCriteria searchCriteria) {
		Criteria c = getCurrentSession().createCriteria(QueueEntry.class, "qe");
		c.createAlias("queue", "q");
		toRestrictions(searchCriteria, "qe", "q").forEach(c::add);
		if (searchCriteria.isLatestPerPatient()) {
			// Keep an entry only if no other entry for the same patient that matches the same criteria
			// started after it (ties broken by id, so exactly one entry survives per patient). The
			// subquery repeats every restriction so "latest" is judged within the requested population.
			DetachedCriteria later = DetachedCriteria.forClass(QueueEntry.class, "later");
			later.createAlias("later.queue", "laterQueue");
			toRestrictions(searchCriteria, "later", "laterQueue").forEach(later::add);
			later.add(Restrictions.eqProperty("later.patient", "qe.patient"));
			later.add(Restrictions.or(Restrictions.gtProperty("later.startedAt", "qe.startedAt"),
			    Restrictions.and(Restrictions.eqProperty("later.startedAt", "qe.startedAt"),
			        Restrictions.gtProperty("later.queueEntryId", "qe.queueEntryId"))));
			later.setProjection(Projections.id());
			c.add(Subqueries.notExists(later));
		}
		return c;
	}
	
	/**
	 * The restrictions the given {@link QueueEntrySearchCriteria} describes, expressed against the
	 * given aliases for the queue entry and its queue, so they can be applied to both the main query
	 * and the latest-per-patient subquery
	 */
	private List<Criterion> toRestrictions(QueueEntrySearchCriteria searchCriteria, String qe, String q) {
		List<Criterion> restrictions = new ArrayList<>();
		if (!searchCriteria.isIncludedVoided()) {
			restrictions.add(Restrictions.eq(qe + ".voided", false));
		}
		addCollectionRestriction(restrictions, qe + ".queue", searchCriteria.getQueues());
		addCollectionRestriction(restrictions, q + ".location", searchCriteria.getLocations());
		addCollectionRestriction(restrictions, q + ".service", searchCriteria.getServices());
		addRestriction(restrictions, qe + ".patient", searchCriteria.getPatient(), Restrictions::eq);
		addRestriction(restrictions, qe + ".visit", searchCriteria.getVisit(), Restrictions::eq);
		addCollectionRestriction(restrictions, qe + ".priority", searchCriteria.getPriorities());
		addCollectionRestriction(restrictions, qe + ".status", searchCriteria.getStatuses());
		addCollectionRestriction(restrictions, qe + ".locationWaitingFor", searchCriteria.getLocationsWaitingFor());
		addCollectionRestriction(restrictions, qe + ".providerWaitingFor", searchCriteria.getProvidersWaitingFor());
		addCollectionRestriction(restrictions, qe + ".queueComingFrom", searchCriteria.getQueuesComingFrom());
		addRestriction(restrictions, qe + ".startedAt", searchCriteria.getStartedOnOrAfter(), Restrictions::ge);
		addRestriction(restrictions, qe + ".startedAt", searchCriteria.getStartedOnOrBefore(), Restrictions::le);
		addRestriction(restrictions, qe + ".startedAt", searchCriteria.getStartedOn(), Restrictions::eq);
		addRestriction(restrictions, qe + ".endedAt", searchCriteria.getEndedOnOrAfter(), Restrictions::ge);
		addRestriction(restrictions, qe + ".endedAt", searchCriteria.getEndedOnOrBefore(), Restrictions::le);
		addRestriction(restrictions, qe + ".endedAt", searchCriteria.getEndedOn(), Restrictions::eq);
		if (searchCriteria.getHasVisit() == Boolean.TRUE) {
			restrictions.add(Restrictions.isNotNull(qe + ".visit"));
		} else if (searchCriteria.getHasVisit() == Boolean.FALSE) {
			restrictions.add(Restrictions.isNull(qe + ".visit"));
		}
		if (searchCriteria.getIsEnded() == Boolean.TRUE) {
			restrictions.add(Restrictions.isNotNull(qe + ".endedAt"));
		} else if (searchCriteria.getIsEnded() == Boolean.FALSE) {
			restrictions.add(Restrictions.isNull(qe + ".endedAt"));
		}
		return restrictions;
	}
	
	private void addRestriction(List<Criterion> restrictions, String property, Object value,
	        BiFunction<String, Object, Criterion> restriction) {
		if (value != null) {
			restrictions.add(restriction.apply(property, value));
		}
	}
	
	/**
	 * A null collection does not limit; an empty one limits to entries where the property is null
	 */
	private void addCollectionRestriction(List<Criterion> restrictions, String property, Collection<?> values) {
		if (values != null) {
			restrictions.add(values.isEmpty() ? Restrictions.isNull(property) : Restrictions.in(property, values));
		}
	}
}
