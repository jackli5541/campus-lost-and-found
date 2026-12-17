-- Run only in an isolated test database after V001__initial_schema.sql.
-- Assertions run against fake data, then all fixture writes are rolled back.
BEGIN;
DO $$
DECLARE
    picker uuid;
    owner_a uuid;
    owner_b uuid;
    cover uuid;
    item_a uuid;
    item_b uuid;
    cat smallint;
    area smallint;
    report uuid;
    candidate uuid;
    taken uuid;
    convo uuid;
BEGIN
    INSERT INTO app_user(email,password_hash,nickname) VALUES ('picker@example.test','fake','拾获者') RETURNING id INTO picker;
    INSERT INTO app_user(email,password_hash,nickname) VALUES ('owner-a@example.test','fake','寻物者甲') RETURNING id INTO owner_a;
    INSERT INTO app_user(email,password_hash,nickname) VALUES ('owner-b@example.test','fake','寻物者乙') RETURNING id INTO owner_b;
    INSERT INTO campus_category(label) VALUES ('数码') RETURNING id INTO cat;
    INSERT INTO campus_area(label,latitude,longitude) VALUES ('测试图书馆',30,110) RETURNING id INTO area;
    INSERT INTO media_asset(owner_id,purpose,object_key,mime_type,byte_size,stage)
        VALUES (picker,'ITEM','fixture-image','image/png',100,'BOUND') RETURNING id INTO cover;
    INSERT INTO found_item(publisher_id,category_id,area_id,name,description,pickup_place,contact_label,cover_media_id)
        VALUES (picker,cat,area,'黑色耳机盒','这是仅测试使用的耳机盒','图书馆','站内联系',cover) RETURNING id INTO item_a;
    INSERT INTO found_item(publisher_id,category_id,area_id,name,description,pickup_place,contact_label,cover_media_id)
        VALUES (picker,cat,area,'红色耳机盒','这是仅测试使用的另一件物品','图书馆','站内联系',cover) RETURNING id INTO item_b;
    INSERT INTO lost_report(owner_id,category_id,area_id,lost_start_at,lost_end_at,public_tags)
        VALUES (owner_a,cat,area,now()-interval '2 hours',now()-interval '1 hour',ARRAY['黑色']) RETURNING id INTO report;
    INSERT INTO match_candidate(lost_report_id,item_id,status,reason,score,item_version,report_version)
        VALUES (report,item_a,'ACTIVE','{}',1,1,1) RETURNING id INTO candidate;
    BEGIN
        INSERT INTO match_candidate(lost_report_id,item_id,status,reason,score,item_version,report_version)
            VALUES (report,item_a,'ACTIVE','{}',1,1,1);
        RAISE EXCEPTION 'duplicate candidate accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO claim(item_id,applicant_id,lost_report_id,candidate_id,proof_cipher)
            VALUES (item_b,owner_a,report,candidate,decode('ff','hex'));
        RAISE EXCEPTION 'candidate and item mismatch accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    INSERT INTO claim(item_id,applicant_id,lost_report_id,candidate_id,proof_cipher,status)
        VALUES (item_a,owner_a,report,candidate,decode('ff','hex'),'HANDOVER') RETURNING id INTO taken;
    BEGIN
        INSERT INTO claim(item_id,applicant_id,proof_cipher,status) VALUES (item_a,owner_b,decode('ff','hex'),'HANDOVER');
        RAISE EXCEPTION 'duplicate handover accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO claim(item_id,applicant_id,proof_cipher) VALUES (item_a,owner_a,decode('ff','hex'));
        RAISE EXCEPTION 'duplicate active applicant accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO match_candidate(lost_report_id,item_id,status,reason,score,item_version,report_version)
        VALUES (report,item_b,'ACTIVE','{}',1,1,1) RETURNING id INTO candidate;
    BEGIN
        INSERT INTO claim(item_id,applicant_id,lost_report_id,candidate_id,proof_cipher)
            VALUES (item_b,owner_a,report,candidate,decode('ff','hex'));
        RAISE EXCEPTION 'duplicate linked report accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    UPDATE claim SET status='COMPLETED' WHERE id=taken;
    UPDATE found_item SET status='CLAIMED',version=version+1 WHERE id=item_a;
    IF NOT EXISTS (SELECT 1 FROM found_item WHERE id=item_a AND is_claimed AND version=2) THEN
        RAISE EXCEPTION 'claim indicator not derived from current state';
    END IF;
    UPDATE found_item SET status='OPEN' WHERE id=item_a;
    IF EXISTS (SELECT 1 FROM found_item WHERE id=item_a AND is_claimed) THEN
        RAISE EXCEPTION 'reopening left claimed indicator set';
    END IF;
    INSERT INTO claim(item_id,applicant_id,proof_cipher) VALUES (item_a,owner_a,decode('ff','hex'));
    INSERT INTO conversation(user_low_id,user_high_id) VALUES (least(owner_a,owner_b),greatest(owner_a,owner_b)) RETURNING id INTO convo;
    BEGIN
        INSERT INTO conversation(user_low_id,user_high_id) VALUES (least(owner_a,owner_b),greatest(owner_a,owner_b));
        RAISE EXCEPTION 'duplicate conversation accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO message(conversation_id,sender_id,client_msg_id) VALUES (convo,owner_a,gen_random_uuid());
        RAISE EXCEPTION 'empty message accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO match_job(subject_kind,subject_id,subject_version) VALUES ('ITEM',item_a,2);
    BEGIN
        INSERT INTO match_job(subject_kind,subject_id,subject_version) VALUES ('ITEM',item_a,2);
        RAISE EXCEPTION 'duplicate match job accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    RAISE NOTICE 'schema checks passed';
END $$;
ROLLBACK;
