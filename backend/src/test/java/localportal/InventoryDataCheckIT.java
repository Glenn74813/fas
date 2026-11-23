package localportal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;

/**
 * The inventory data hold together: stock layers, balances and stock cards agree; every receipt, issue, transfer,
 * adjustment, return and count matches its document, its purchase order and its journal; and the GL inventory account
 * equals the stock on hand. Checked on the demo data; the report is written to target/inventory-check.txt.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class InventoryDataCheckIT {

    @Autowired
    JdbcClient jdbc;

    @Test
    void audit() throws Exception {
        var checks = new LinkedHashMap<String, String>();
        // ---- stock ledger internal consistency
        checks.put("balance = open lots", """
                SELECT b.item_id, b.warehouse_id, b.fund_code, b.quantity, b.total_cost, l.q, l.c FROM inv.stock_balance b
                LEFT JOIN (SELECT item_id, warehouse_id, fund_code, SUM(qty_remaining) q, SUM(cost_remaining) c FROM inv.stock_lot GROUP BY item_id, warehouse_id, fund_code) l
                  ON l.item_id = b.item_id AND l.warehouse_id = b.warehouse_id AND l.fund_code = b.fund_code
                WHERE ABS(b.quantity - ISNULL(l.q, 0)) > 0.0001 OR ABS(b.total_cost - ISNULL(l.c, 0)) > 0.01""");
        checks.put("lots without a balance row", """
                SELECT l.item_id, l.warehouse_id, l.fund_code, SUM(l.qty_remaining) FROM inv.stock_lot l
                WHERE NOT EXISTS (SELECT 1 FROM inv.stock_balance b WHERE b.item_id = l.item_id AND b.warehouse_id = l.warehouse_id AND b.fund_code = l.fund_code)
                GROUP BY l.item_id, l.warehouse_id, l.fund_code HAVING SUM(l.qty_remaining) > 0""");
        checks.put("balance = sum of movements", """
                SELECT b.item_id, b.warehouse_id, b.fund_code, b.quantity, b.total_cost, m.q, m.c FROM inv.stock_balance b
                LEFT JOIN (SELECT item_id, warehouse_id, fund_code, SUM(quantity) q, SUM(total_cost) c FROM inv.stock_movement GROUP BY item_id, warehouse_id, fund_code) m
                  ON m.item_id = b.item_id AND m.warehouse_id = b.warehouse_id AND m.fund_code = b.fund_code
                WHERE ABS(b.quantity - ISNULL(m.q, 0)) > 0.0001 OR ABS(b.total_cost - ISNULL(m.c, 0)) > 0.01""");
        checks.put("balance = last stock-card line", """
                SELECT b.item_id, b.warehouse_id, b.fund_code, b.quantity, b.total_cost, m.balance_qty, m.balance_cost FROM inv.stock_balance b
                CROSS APPLY (SELECT TOP 1 balance_qty, balance_cost FROM inv.stock_movement m WHERE m.item_id = b.item_id AND m.warehouse_id = b.warehouse_id
                             AND m.fund_code = b.fund_code ORDER BY m.id DESC) m
                WHERE ABS(b.quantity - m.balance_qty) > 0.0001 OR ABS(b.total_cost - m.balance_cost) > 0.01""");
        checks.put("stock-card running balance (posting order)", """
                SELECT * FROM (SELECT id, item_id, warehouse_id, fund_code, doc_no, balance_qty, balance_cost,
                  SUM(quantity) OVER (PARTITION BY item_id, warehouse_id, fund_code ORDER BY id) rq,
                  SUM(total_cost) OVER (PARTITION BY item_id, warehouse_id, fund_code ORDER BY id) rc FROM inv.stock_movement) x
                WHERE ABS(balance_qty - rq) > 0.0001 OR ABS(balance_cost - rc) > 0.01""");
        checks.put("stock card out of date order (later id, earlier date)", """
                SELECT a.item_id, a.warehouse_id, a.doc_no, a.movement_date, b.doc_no, b.movement_date FROM inv.stock_movement a
                JOIN inv.stock_movement b ON b.item_id = a.item_id AND b.warehouse_id = a.warehouse_id AND b.fund_code = a.fund_code AND b.id > a.id AND b.movement_date < a.movement_date""");
        checks.put("movement total = qty x unit cost", """
                SELECT id, doc_no, quantity, unit_cost, total_cost FROM inv.stock_movement WHERE movement_type <> 'REVALUE' AND ABS(quantity * unit_cost - total_cost) > 0.05""");
        checks.put("movement sign wrong", """
                SELECT id, movement_type, doc_no, quantity, total_cost FROM inv.stock_movement
                WHERE (movement_type = 'RECEIPT' AND quantity <= 0) OR (movement_type = 'ISSUE' AND quantity >= 0)
                   OR (movement_type <> 'REVALUE' AND SIGN(quantity) <> SIGN(total_cost) AND total_cost <> 0)
                   OR (movement_type = 'REVALUE' AND (quantity <> 0 OR total_cost >= 0))""");
        checks.put("lot cost left vs qty left", """
                SELECT l.id, l.source_ref, l.qty_remaining, l.unit_cost, l.cost_remaining FROM inv.stock_lot l
                JOIN inv.item i ON i.id = l.item_id JOIN inv.item_category c ON c.id = i.category_id
                WHERE (l.qty_remaining = 0 AND l.cost_remaining <> 0) OR l.cost_remaining < 0
                   -- a FIFO layer keeps its receipt cost unless the stock was written down (REVALUE)
                   OR (c.costing_method = 'FIFO' AND ABS(l.qty_remaining * l.unit_cost - l.cost_remaining) > 0.05
                       AND NOT EXISTS (SELECT 1 FROM inv.stock_movement m WHERE m.item_id = l.item_id AND m.warehouse_id = l.warehouse_id
                                       AND m.fund_code = l.fund_code AND m.movement_type = 'REVALUE'))""");
        checks.put("movements/lots of non-stocked items", """
                SELECT i.item_code, COUNT(*) FROM inv.stock_movement m JOIN inv.item i ON i.id = m.item_id WHERE i.stocked = 0 GROUP BY i.item_code""");
        checks.put("future-dated movements", "SELECT id, doc_no, movement_date FROM inv.stock_movement WHERE movement_date > CAST(GETDATE() AS DATE)");
        // ---- receiving (IAR) against procurement
        checks.put("IAR vs its PO (number, supplier, fund)", """
                SELECT r.iar_no, r.po_no, p.po_no, r.supplier_id, p.supplier_id, r.fund_code, p.fund_code FROM inv.iar r
                LEFT JOIN procurement.purchase_order p ON p.public_id = r.po_id
                WHERE p.id IS NULL OR p.po_no <> r.po_no OR p.supplier_id <> r.supplier_id OR p.fund_code <> r.fund_code""");
        checks.put("IAR line vs PO line (PO, unit, price, description)", """
                SELECT r.iar_no, l.line_no, l.description, pl.description, l.unit, pl.unit, l.unit_cost, pl.unit_price FROM inv.iar_line l
                JOIN inv.iar r ON r.id = l.iar_id LEFT JOIN procurement.po_line pl ON pl.id = l.po_line_id
                LEFT JOIN procurement.purchase_order p ON p.id = pl.po_id
                WHERE pl.id IS NULL OR p.public_id <> r.po_id OR l.unit <> pl.unit OR l.unit_cost <> pl.unit_price OR l.description <> pl.description""");
        checks.put("IAR line amount = accepted x cost", "SELECT iar_id, line_no, qty_accepted, unit_cost, amount FROM inv.iar_line WHERE ABS(qty_accepted * unit_cost - amount) > 0.01");
        checks.put("IAR line item unit differs from item master", """
                SELECT r.iar_no, l.line_no, i.item_code, l.unit, i.unit FROM inv.iar_line l JOIN inv.iar r ON r.id = l.iar_id JOIN inv.item i ON i.id = l.item_id WHERE l.unit <> i.unit""");
        checks.put("PO line delivered = accepted IARs - returns", """
                SELECT p.po_no, pl.line_no, pl.quantity, pl.delivered_qty, ISNULL(a.q, 0) accepted, ISNULL(rt.q, 0) returned FROM procurement.po_line pl
                JOIN procurement.purchase_order p ON p.id = pl.po_id
                LEFT JOIN (SELECT l.po_line_id, SUM(l.qty_accepted) q FROM inv.iar_line l JOIN inv.iar r ON r.id = l.iar_id WHERE r.status = 'ACCEPTED' GROUP BY l.po_line_id) a ON a.po_line_id = pl.id
                LEFT JOIN (SELECT il.po_line_id, SUM(ABS(sl.quantity)) q FROM inv.stock_document_line sl JOIN inv.stock_document d ON d.id = sl.document_id
                           JOIN inv.iar_line il ON il.id = sl.iar_line_id WHERE d.doc_type = 'RETURN' AND d.status = 'APPROVED' GROUP BY il.po_line_id) rt ON rt.po_line_id = pl.id
                WHERE ABS(pl.delivered_qty - (ISNULL(a.q, 0) - ISNULL(rt.q, 0))) > 0.0001""");
        checks.put("IAR delivered before its PO date", """
                SELECT r.iar_no, r.delivery_date, p.po_date FROM inv.iar r JOIN procurement.purchase_order p ON p.public_id = r.po_id WHERE r.delivery_date < p.po_date""");
        checks.put("accepted IAR stocked line has no receipt movement", """
                SELECT r.iar_no, i.item_code, l.qty_accepted, m.q FROM inv.iar_line l JOIN inv.iar r ON r.id = l.iar_id JOIN inv.item i ON i.id = l.item_id
                OUTER APPLY (SELECT SUM(quantity) q FROM inv.stock_movement m WHERE m.doc_type = 'IAR' AND m.doc_no = r.iar_no AND m.item_id = l.item_id) m
                WHERE r.status = 'ACCEPTED' AND i.stocked = 1 AND l.qty_accepted > 0 AND ABS(ISNULL(m.q, 0) - (SELECT SUM(l2.qty_accepted) FROM inv.iar_line l2 WHERE l2.iar_id = r.id AND l2.item_id = l.item_id)) > 0.0001""");
        checks.put("receipt movement vs IAR (date, warehouse, fund, supplier, DR)", """
                SELECT m.id, m.doc_no, m.movement_date, r.delivery_date, m.warehouse_id, r.warehouse_id, m.supplier_id, r.supplier_id, m.dr_no, r.dr_no, m.po_no, r.po_no FROM inv.stock_movement m
                JOIN inv.iar r ON r.iar_no = m.doc_no WHERE m.doc_type = 'IAR'
                  AND (m.warehouse_id <> r.warehouse_id OR m.fund_code <> r.fund_code OR ISNULL(m.supplier_id, -1) <> r.supplier_id OR ISNULL(m.dr_no, '') <> r.dr_no OR ISNULL(m.po_no, '') <> r.po_no)""");
        checks.put("receipt movement / lot with no accepted IAR", """
                SELECT 'movement', m.doc_no FROM inv.stock_movement m WHERE m.doc_type = 'IAR' AND NOT EXISTS (SELECT 1 FROM inv.iar r WHERE r.iar_no = m.doc_no AND r.status = 'ACCEPTED')
                UNION ALL SELECT 'lot', l.source_ref FROM inv.stock_lot l WHERE NOT EXISTS (SELECT 1 FROM inv.iar r WHERE r.iar_no = l.source_ref AND r.status = 'ACCEPTED')
                  AND NOT EXISTS (SELECT 1 FROM inv.stock_document d WHERE d.doc_no = l.source_ref)""");
        checks.put("IAR status vs journal", """
                SELECT r.iar_no, r.status, r.journal_id, j.status FROM inv.iar r LEFT JOIN acct.journal j ON j.public_id = r.journal_id
                WHERE (r.status = 'ACCEPTED' AND (j.id IS NULL OR j.status NOT IN ('POSTED'))) OR (r.status <> 'ACCEPTED' AND r.journal_id IS NOT NULL)""");
        checks.put("IAR journal amount = accepted value", """
                SELECT r.iar_no, j.total_debit, v.amt FROM inv.iar r JOIN acct.journal j ON j.public_id = r.journal_id
                CROSS APPLY (SELECT SUM(amount) amt FROM inv.iar_line l WHERE l.iar_id = r.id) v WHERE ABS(j.total_debit - v.amt) > 0.01""");
        checks.put("non-accepted IAR left stock", """
                SELECT r.iar_no, r.status FROM inv.iar r WHERE r.status <> 'ACCEPTED' AND r.iar_no IS NOT NULL
                  AND EXISTS (SELECT 1 FROM inv.stock_movement m WHERE m.doc_type = 'IAR' AND m.doc_no = r.iar_no)""");
        checks.put("AP invoice receipts vs IAR line (exists, IAR no, DR, qty)", """
                SELECT ir.id, ir.iar_no, r.iar_no, ir.dr_no, r.dr_no, ir.quantity, l.qty_accepted FROM ap.invoice_receipt ir
                LEFT JOIN inv.iar_line l ON l.id = ir.iar_line_id LEFT JOIN inv.iar r ON r.id = l.iar_id
                WHERE l.id IS NULL OR r.iar_no <> ir.iar_no OR r.dr_no <> ir.dr_no OR r.status <> 'ACCEPTED'""");
        checks.put("IAR line invoiced more than accepted", """
                SELECT l.iar_id, l.line_no, l.qty_accepted, SUM(ir.quantity) FROM ap.invoice_receipt ir JOIN inv.iar_line l ON l.id = ir.iar_line_id
                JOIN ap.supplier_invoice_line sl ON sl.id = ir.invoice_line_id JOIN ap.supplier_invoice si ON si.id = sl.invoice_id
                WHERE si.status IN ('PENDING_APPROVAL', 'APPROVED', 'VOUCHERED', 'PAID') GROUP BY l.iar_id, l.line_no, l.qty_accepted HAVING SUM(ir.quantity) > l.qty_accepted""");
        // ---- issues (RIS)
        checks.put("issued RIS line vs issue movements", """
                SELECT r.ris_no, i.item_code, l.qty_issued, l.total_cost, m.q, m.c FROM inv.ris_line l JOIN inv.ris r ON r.id = l.ris_id JOIN inv.item i ON i.id = l.item_id
                OUTER APPLY (SELECT -SUM(quantity) q, -SUM(total_cost) c FROM inv.stock_movement m WHERE m.doc_type = 'RIS' AND m.doc_no = r.ris_no AND m.item_id = l.item_id) m
                WHERE r.status = 'ISSUED' AND (ABS(l.qty_issued - ISNULL(m.q, 0)) > 0.0001 OR ABS(ISNULL(l.total_cost, 0) - ISNULL(m.c, 0)) > 0.01)""");
        checks.put("issue movement vs RIS (warehouse, fund, office, date)", """
                SELECT m.id, m.doc_no, m.warehouse_id, r.warehouse_id, m.org_unit_id, r.org_unit_id, m.movement_date, r.ris_date, CAST(r.issued_at AS DATE) FROM inv.stock_movement m
                JOIN inv.ris r ON r.ris_no = m.doc_no WHERE m.doc_type = 'RIS'
                  AND (m.warehouse_id <> r.warehouse_id OR m.fund_code <> r.fund_code OR ISNULL(m.org_unit_id, -1) <> r.org_unit_id OR m.movement_date < r.ris_date)""");
        checks.put("issue movement with no issued RIS", """
                SELECT m.doc_no FROM inv.stock_movement m WHERE m.doc_type = 'RIS' AND NOT EXISTS (SELECT 1 FROM inv.ris r WHERE r.ris_no = m.doc_no AND r.status = 'ISSUED')""");
        checks.put("RIS line cost = qty x unit cost", """
                SELECT ris_id, line_no, qty_issued, unit_cost, total_cost FROM inv.ris_line WHERE total_cost IS NOT NULL AND ABS(qty_issued * ISNULL(unit_cost, 0) - total_cost) > 0.05""");
        checks.put("RIS status vs journal and issue fields", """
                SELECT r.ris_no, r.status, r.journal_id, j.status, r.issued_by, r.approved_by FROM inv.ris r LEFT JOIN acct.journal j ON j.public_id = r.journal_id
                WHERE (r.status = 'ISSUED' AND (j.id IS NULL OR j.status <> 'POSTED' OR r.issued_by IS NULL OR r.approved_by IS NULL))
                   OR (r.status <> 'ISSUED' AND r.journal_id IS NOT NULL)
                   OR (r.status IN ('DRAFT', 'PENDING') AND EXISTS (SELECT 1 FROM inv.ris_line l WHERE l.ris_id = r.id AND l.qty_issued > 0))""");
        checks.put("RIS journal amount = cost issued", """
                SELECT r.ris_no, j.total_debit, v.c FROM inv.ris r JOIN acct.journal j ON j.public_id = r.journal_id
                CROSS APPLY (SELECT SUM(total_cost) c FROM inv.ris_line l WHERE l.ris_id = r.id) v WHERE ABS(j.total_debit - v.c) > 0.01""");
        checks.put("RIS approved/issued by its requester", "SELECT ris_no, requested_by, approved_by, issued_by FROM inv.ris WHERE approved_by = requested_by");
        // ---- transfers, adjustments, returns, counts
        checks.put("approved stock document vs movements and journal", """
                SELECT d.doc_type, d.doc_no, d.status, d.journal_id, j.status, (SELECT COUNT(*) FROM inv.stock_movement m WHERE m.doc_no = d.doc_no) moves FROM inv.stock_document d
                LEFT JOIN acct.journal j ON j.public_id = d.journal_id
                WHERE (d.status = 'APPROVED' AND (j.id IS NULL OR j.status <> 'POSTED' OR NOT EXISTS (SELECT 1 FROM inv.stock_movement m WHERE m.doc_no = d.doc_no)))
                   OR (d.status <> 'APPROVED' AND (d.journal_id IS NOT NULL OR EXISTS (SELECT 1 FROM inv.stock_movement m WHERE m.doc_no = d.doc_no AND d.doc_no IS NOT NULL)))""");
        checks.put("transfer out = transfer in", """
                SELECT d.doc_no, m.item_id, SUM(m.quantity), SUM(m.total_cost) FROM inv.stock_document d JOIN inv.stock_movement m ON m.doc_no = d.doc_no
                WHERE d.doc_type = 'TRANSFER' GROUP BY d.doc_no, m.item_id HAVING ABS(SUM(m.quantity)) > 0.0001 OR ABS(SUM(m.total_cost)) > 0.01""");
        checks.put("stock document line qty vs movements", """
                SELECT d.doc_type, d.doc_no, i.item_code, sl.quantity, m.q FROM inv.stock_document_line sl JOIN inv.stock_document d ON d.id = sl.document_id JOIN inv.item i ON i.id = sl.item_id
                OUTER APPLY (SELECT SUM(mv.quantity) q, SUM(CASE WHEN mv.quantity < 0 THEN -mv.quantity ELSE 0 END) o
                             FROM inv.stock_movement mv WHERE mv.doc_no = d.doc_no AND mv.item_id = sl.item_id) m
                WHERE d.status = 'APPROVED' AND i.stocked = 1
                  AND ABS(CASE WHEN d.doc_type = 'RETURN' THEN -ABS(sl.quantity) WHEN d.doc_type = 'TRANSFER' THEN ABS(sl.quantity) ELSE sl.quantity END
                          - CASE WHEN d.doc_type = 'TRANSFER' THEN ISNULL(m.o, 0) ELSE ISNULL(m.q, 0) END) > 0.0001""");
        checks.put("return vs its IAR (number, PO, supplier)", """
                SELECT d.doc_no, d.iar_no, r.iar_no, d.po_no, r.po_no, d.supplier_id, r.supplier_id FROM inv.stock_document d LEFT JOIN inv.iar r ON r.public_id = d.iar_id
                WHERE d.doc_type = 'RETURN' AND (r.id IS NULL OR r.iar_no <> d.iar_no OR r.po_no <> d.po_no OR r.supplier_id <> d.supplier_id OR r.po_id <> d.po_id)""");
        checks.put("return line from another IAR / over accepted", """
                SELECT d.doc_no, sl.line_no, il.iar_id, r.id, sl.quantity, il.qty_accepted FROM inv.stock_document_line sl JOIN inv.stock_document d ON d.id = sl.document_id
                JOIN inv.iar r ON r.public_id = d.iar_id LEFT JOIN inv.iar_line il ON il.id = sl.iar_line_id
                WHERE d.doc_type = 'RETURN' AND (il.id IS NULL OR il.iar_id <> r.id OR ABS(sl.quantity) > il.qty_accepted)""");
        checks.put("count vs its adjustment", """
                SELECT c.id, c.status, c.adjustment_id, d.doc_type, d.status, d.count_id, d.warehouse_id, c.warehouse_id FROM inv.physical_count c LEFT JOIN inv.stock_document d ON d.id = c.adjustment_id
                WHERE (c.adjustment_id IS NOT NULL AND (d.doc_type <> 'ADJUSTMENT' OR d.count_id <> c.id OR d.warehouse_id <> c.warehouse_id OR d.fund_code <> c.fund_code))
                   OR (c.status = 'APPROVED' AND c.adjustment_id IS NULL AND EXISTS (SELECT 1 FROM inv.physical_count_line l WHERE l.count_id = c.id AND l.counted_qty IS NOT NULL AND l.counted_qty <> l.system_qty))""");
        checks.put("count variance vs adjustment lines", """
                SELECT c.id, i.item_code, l.system_qty, l.counted_qty, al.quantity FROM inv.physical_count c JOIN inv.physical_count_line l ON l.count_id = c.id JOIN inv.item i ON i.id = l.item_id
                LEFT JOIN inv.stock_document_line al ON al.document_id = c.adjustment_id AND al.item_id = l.item_id
                WHERE c.adjustment_id IS NOT NULL AND l.counted_qty IS NOT NULL AND ABS((l.counted_qty - l.system_qty) - ISNULL(al.quantity, 0)) > 0.0001""");
        checks.put("count line system cost vs qty", "SELECT count_id, item_id, system_qty, system_cost FROM inv.physical_count_line WHERE (system_qty = 0 AND system_cost <> 0) OR system_cost < 0");
        // ---- general ledger
        checks.put("inventory journals unbalanced or not posted", """
                SELECT j.journal_no, j.source_module, j.source_ref, j.status, j.total_debit, j.total_credit, SUM(l.debit), SUM(l.credit) FROM acct.journal j JOIN acct.journal_line l ON l.journal_id = j.id
                WHERE j.source_module = 'inventory' GROUP BY j.journal_no, j.source_module, j.source_ref, j.status, j.total_debit, j.total_credit
                HAVING SUM(l.debit) <> SUM(l.credit) OR SUM(l.debit) <> j.total_debit OR j.status <> 'POSTED'""");
        checks.put("GL inventory account vs stock ledger, by fund", """
                SELECT ISNULL(g.fund_code, s.fund_code) fund, g.gl, s.stock FROM
                  (SELECT l.fund_code, SUM(l.debit - l.credit) gl FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                   WHERE j.status IN ('POSTED', 'REVERSED') AND a.code IN (SELECT account_code FROM acct.posting_rule WHERE event_type = 'INVENTORY' AND account_role = 'STOCK' AND status = 'APPROVED')
                   GROUP BY l.fund_code) g
                FULL JOIN (SELECT fund_code, SUM(total_cost) stock FROM inv.stock_balance GROUP BY fund_code) s ON s.fund_code = g.fund_code
                WHERE ABS(ISNULL(g.gl, 0) - ISNULL(s.stock, 0)) > 0.01""");
        checks.put("GL inventory postings from outside inventory", """
                SELECT j.journal_no, j.source_module, j.source_ref, l.fund_code, l.debit, l.credit FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.source_module <> 'inventory'
                  AND a.code IN (SELECT account_code FROM acct.posting_rule WHERE event_type = 'INVENTORY' AND account_role = 'STOCK' AND status = 'APPROVED')""");
        checks.put("inventory journal source_ref with no document", """
                SELECT j.journal_no, j.source_ref, j.description FROM acct.journal j WHERE j.source_module = 'inventory'
                  AND NOT EXISTS (SELECT 1 FROM inv.iar r WHERE r.journal_id = j.public_id) AND NOT EXISTS (SELECT 1 FROM inv.ris r WHERE r.journal_id = j.public_id)
                  AND NOT EXISTS (SELECT 1 FROM inv.stock_document d WHERE d.journal_id = j.public_id)
                  AND NOT EXISTS (SELECT 1 FROM inv.write_down w WHERE w.journal_id = j.public_id)""");
        // ---- master data
        checks.put("reorder point below critical level", "SELECT item_code, reorder_point, critical_level FROM inv.item WHERE reorder_point IS NOT NULL AND critical_level IS NOT NULL AND reorder_point < critical_level");
        checks.put("stocked item without reorder point", "SELECT item_code, name FROM inv.item WHERE stocked = 1 AND active = 1 AND reorder_point IS NULL");
        checks.put("inactive item with stock", "SELECT i.item_code, SUM(b.quantity) FROM inv.item i JOIN inv.stock_balance b ON b.item_id = i.id WHERE i.active = 0 GROUP BY i.item_code HAVING SUM(b.quantity) > 0");
        checks.put("non-stocked item with balance", "SELECT i.item_code FROM inv.item i JOIN inv.stock_balance b ON b.item_id = i.id WHERE i.stocked = 0");
        checks.put("warehouse cycle or inactive parent", "SELECT w.code, p.code FROM inv.warehouse w JOIN inv.warehouse p ON p.id = w.parent_id WHERE p.id = w.id OR (w.active = 1 AND p.active = 0)");
        checks.put("PR/PO item codes not in item master", """
                SELECT 'asset', a.item_code FROM fa.asset a WHERE a.item_code IS NOT NULL AND NOT EXISTS (SELECT 1 FROM inv.item i WHERE i.item_code = a.item_code)
                UNION ALL SELECT 'pr line', l.item_code FROM procurement.pr_line l WHERE l.item_code IS NOT NULL AND NOT EXISTS (SELECT 1 FROM inv.item i WHERE i.item_code = l.item_code)""");
        checks.put("IAR line item differs from its PR line item", """
                SELECT r.iar_no, l.line_no, i.item_code, prl.item_code FROM inv.iar_line l JOIN inv.iar r ON r.id = l.iar_id JOIN procurement.po_line pl ON pl.id = l.po_line_id
                JOIN procurement.pr_line prl ON prl.id = pl.pr_line_id LEFT JOIN inv.item i ON i.id = l.item_id WHERE ISNULL(i.item_code, '') <> ISNULL(prl.item_code, '')""");
        checks.put("stocked IAR line without an item / non-stock line with item", """
                SELECT r.iar_no, l.line_no, l.description, l.item_id FROM inv.iar_line l JOIN inv.iar r ON r.id = l.iar_id
                LEFT JOIN procurement.po_line pl ON pl.id = l.po_line_id LEFT JOIN procurement.pr_line prl ON prl.id = pl.pr_line_id
                WHERE l.item_id IS NULL AND prl.item_code IS NOT NULL AND EXISTS (SELECT 1 FROM inv.item i WHERE i.item_code = prl.item_code AND i.stocked = 1)""");

        var out = new StringBuilder();
        var summary = new StringBuilder();
        for (var e : checks.entrySet()) {
            List<Map<String, Object>> rows;
            try {
                rows = jdbc.sql(e.getValue()).query().listOfRows();
            } catch (RuntimeException ex) {
                summary.append("ERROR  ").append(e.getKey()).append(": ").append(org.springframework.core.NestedExceptionUtils.getMostSpecificCause(ex).getMessage()).append('\n');
                continue;
            }
            summary.append(rows.isEmpty() ? "ok     " : "FAIL " + rows.size() + "  ").append(e.getKey()).append('\n');
            if (!rows.isEmpty()) {
                out.append("\n== ").append(e.getKey()).append('\n');
                rows.stream().limit(15).forEach(r -> out.append("  ").append(r.values()).append('\n'));
            }
        }
        var counts = new StringBuilder("\n== counts\n");
        for (var t : new String[] {"inv.item", "inv.item_category", "inv.warehouse", "inv.iar", "inv.iar_line", "inv.stock_lot", "inv.stock_balance", "inv.stock_movement", "inv.ris",
            "inv.ris_line", "inv.stock_document", "inv.physical_count", "procurement.purchase_order", "ap.invoice_receipt"}) {
            counts.append("  ").append(t).append(": ").append(jdbc.sql("SELECT COUNT(*) FROM " + t).query(Integer.class).single()).append('\n');
        }
        counts.append(jdbc.sql("SELECT STRING_AGG(CONCAT(status, '=', n), ', ') FROM (SELECT status, COUNT(*) n FROM inv.iar GROUP BY status) x").query(String.class).single()).append('\n');
        counts.append(jdbc.sql("SELECT STRING_AGG(CONCAT(status, '=', n), ', ') FROM (SELECT status, COUNT(*) n FROM inv.ris GROUP BY status) x").query(String.class).single()).append('\n');
        counts.append(jdbc.sql("SELECT STRING_AGG(CONCAT(doc_type, '/', status, '=', n), ', ') FROM (SELECT doc_type, status, COUNT(*) n FROM inv.stock_document GROUP BY doc_type, status) x").query(String.class).single()).append('\n');
        Files.writeString(Path.of("target/inventory-check.txt"), summary + out.toString() + counts);
        org.assertj.core.api.Assertions.assertThat(summary.toString()).as(out.toString()).doesNotContain("FAIL").doesNotContain("ERROR");
    }
}
