package com.app.office;

/**
 * The SQL of the office boy's credit, kept out of the controller that answers the calls.
 *
 * <p>A controller says what a request means; the statements that read and write the rows live here, one name per
 * question, so the same query is not written twice with two subtly different meanings and a change to the table is a
 * change in one place. Nothing here decides anything: the rules stay in the controller and in {@link OfficeRules}.
 */
final class OfficeCreditQueries {
    private OfficeCreditQueries() {}

    /** One credit line with everything a screen needs: who, for what, how much, and where it stands. */
    static final String LINE = "select c.id,c.employee_id,e.full_name,c.provider_employee_id,p.full_name,c.order_id,c.amount,c.due_date,c.status,c.paid_at,"
            + "c.request_id,c.source,coalesce((select string_agg(i.name, ' + ' order by i.name) from office.order_items i where i.order_id=c.order_id),"
            + "(select r.name from office.requests r where r.id=c.request_id)),"
            + "c.refunded_at,c.refund_reason,"
            + "(select r.status from office.requests r where r.id=c.request_id),"
            + "(select o.status from office.orders o where o.id=c.order_id) "
            + "from office.provider_credit c join company.employees e on e.id=c.employee_id join company.employees p on p.id=c.provider_employee_id ";

    /** What one person owes the office boy. */
    static final String MINE = LINE + "where c.tenant_id=? and c.employee_id=? order by c.status,c.due_date desc";

    /** Every line of one office boy's book, or of the whole office for an administrator. */
    static final String BY_PROVIDER = LINE + "where c.tenant_id=? and c.provider_employee_id=? order by c.status,c.due_date";
    static final String ALL = LINE + "where c.tenant_id=? order by c.status,c.due_date";

    /** The money he has already given back, newest first. */
    static final String REFUNDED_BY_PROVIDER = LINE + "where c.tenant_id=? and c.provider_employee_id=? and c.status='REFUNDED' order by c.refunded_at desc";
    static final String REFUNDED_ALL = LINE + "where c.tenant_id=? and c.status='REFUNDED' order by c.refunded_at desc";

    static final String ONE = LINE + "where c.tenant_id=? and c.id=?";

    /**
     * His whole position in one row: the cash and the week still owed to him (split by how the thing was paid for), the
     * salary tab the company collects through him, what is in his hand and what he has given back.
     */
    static final String SUMMARY_HEAD = "select "
            + "coalesce(sum(case when c.status='DUE' and coalesce(o.payment_method,r.payment_method)='CASH' then c.amount end),0) cash, "
            + "coalesce(sum(case when c.status='DUE' and coalesce(o.payment_method,r.payment_method)='CREDIT_WEEK' then c.amount end),0) week, "
            + "coalesce(sum(case when c.status='DUE' then c.amount end),0) owed, "
            + "coalesce(sum(case when c.status='PAID' then c.amount end),0) in_hand, "
            + "coalesce(sum(case when c.status='REFUNDED' then c.amount end),0) given_back "
            + "from office.provider_credit c left join office.orders o on o.id=c.order_id left join office.requests r on r.id=c.request_id "
            + "where c.tenant_id=?";

    /**
     * One employee's company-tab balance: the same sum of his ledger entries the accounts list and his own statement
     * read, so "آجل مرتب" is a number somebody can open and check line by line, not a figure of its own.
     */
    static final String BALANCE_PER_EMPLOYEE = "coalesce((select sum(l.amount) from office.ledger_entries l "
            + "where l.tenant_id=e.tenant_id and l.employee_id=e.id),0)";

    /**
     * The people whose company tab one office boy collects: the same rule the accounts list uses, so the total and the
     * rows he can open are the same population. Two placeholders, both his employee id.
     */
    static final String VISIBLE_SCOPE = " and (exists (select 1 from office.orders o where o.tenant_id=e.tenant_id and o.employee_id=e.id and "
            + OfficeSupport.providerSees("o") + ") or exists (select 1 from office.requests rq where rq.tenant_id=e.tenant_id and rq.employee_id=e.id and "
            + OfficeSupport.providerSees("rq") + "))";

    /** The company's tab, summed per person and only where it is a debt: one person's credit does not hide another's. */
    static final String SALARY_TAB = "select coalesce(sum(greatest(bal,0)),0) from ("
            + "select " + BALANCE_PER_EMPLOYEE + " bal from company.employees e where e.tenant_id=?" + "SCOPE) t";

    /** Who owes what on the company tab, one row per person: what the total is made of. */
    static final String SALARY_TAB_ROWS = "select e.id,e.full_name," + BALANCE_PER_EMPLOYEE + " bal from company.employees e "
            + "where e.tenant_id=?" + "SCOPE and " + BALANCE_PER_EMPLOYEE + " > 0 order by bal desc";

    /** One line locked for a change, with the facts the change needs. */
    static final String LOCK_FOR_REFUND = "select employee_id,provider_employee_id,status,amount,request_id,order_id from office.provider_credit where tenant_id=? and id=? for update";
    static final String LOCK_FOR_PAID = "select employee_id,provider_employee_id,status,amount from office.provider_credit where tenant_id=? and id=? for update";
    static final String MARK_REFUNDED = "update office.provider_credit set status='REFUNDED',refunded_at=now(),refunded_by=?,refund_reason=? where tenant_id=? and id=?";
    static final String REQUEST_STATUS = "select status from office.requests where tenant_id=? and id=?";
    static final String ORDER_STATUS = "select status from office.orders where tenant_id=? and id=?";
}
