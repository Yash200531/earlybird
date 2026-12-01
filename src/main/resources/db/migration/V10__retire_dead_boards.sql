-- Issue #108: boards whose companies removed them. Cursor moved to its own careers page with no public board, and
-- Sagent India's Greenhouse board is gone; both answer 404. They're dropped from the seed list too, but that never
-- touches existing rows, so they're switched off here. Nightly maintenance still retries disabled boards, and
-- re-enables one if it ever answers with jobs again.
update boards
set enabled = false,
    last_error = 'retired: the company removed this board (issue #108)'
where (source, token) in (('ashby', 'cursor'), ('greenhouse', 'sagentindia'));
