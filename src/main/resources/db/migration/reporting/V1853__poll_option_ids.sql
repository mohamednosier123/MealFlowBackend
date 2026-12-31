-- A poll option needs an identity of its own: a vote must point at an option, not at the words of the option.
-- Stored as [{id,text}] instead of ["text"], and every existing vote is moved to the id of the text it chose.

update team_polls
   set options = coalesce((
       select jsonb_agg(jsonb_build_object('id', gen_random_uuid()::text, 'text', t.value) order by t.ord)
         from jsonb_array_elements_text(options) with ordinality as t(value, ord)
   ), '[]'::jsonb)
 where jsonb_typeof(options) = 'array'
   and (jsonb_array_length(options) = 0 or jsonb_typeof(options -> 0) = 'string');

update team_poll_votes v
   set option_id = o.value ->> 'id'
  from team_polls p
  cross join lateral jsonb_array_elements(p.options) o(value)
 where p.id = v.poll_id
   and (o.value ->> 'text') = v.option_id;
