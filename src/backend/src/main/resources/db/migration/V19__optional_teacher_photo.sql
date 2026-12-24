ALTER TABLE campus_entities
    DROP CHECK ck_campus_entity_fields,
    ADD CONSTRAINT ck_campus_entry_fields CHECK (
        (type='DISH' AND campus<>'' AND cafeteria<>'' AND floor<>'' AND department=''
            AND image_url IS NOT NULL AND location_description IS NOT NULL)
        OR (type='TEACHER' AND department<>'' AND campus='' AND cafeteria='' AND floor=''
            AND location_description IS NULL)
    );
