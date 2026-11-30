-- Playback (Week 4) asks "every aircraft in this area between t1 and t2", which the primary key
-- (icao24, position_time) cannot answer without scanning whole partitions. An index on time alone also makes
-- the oldest/newest recorded time instant. Created on the partitioned parent, so every daily partition
-- (existing and future) gets its own copy.
CREATE INDEX aircraft_position_time_idx ON aircraft_position (position_time);
