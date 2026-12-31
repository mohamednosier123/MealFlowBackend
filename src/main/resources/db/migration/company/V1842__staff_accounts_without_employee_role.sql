-- A kitchen, a finance desk, a buffet operator and a coordinator are on the payroll but do not order food.
-- The demo accounts carried the EMPLOYEE role, so their home opened on an allowance they never use.
DELETE FROM identity.user_roles ur
 USING identity.users u
 WHERE ur.user_id = u.id
   AND ur.role = 'EMPLOYEE'
   AND u.email IN ('vendor@demo.local', 'finance@demo.local', 'buffet@demo.local', 'coordinator@demo.local');
