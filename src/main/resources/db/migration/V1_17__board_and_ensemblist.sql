-- Ensemblist is the only task of Ensemble: its name says nothing under the category's heading (V1_16)
UPDATE task
SET show_name = 0
WHERE uuid = '4d95efdf-539d-3bf9-a604-b7ef53ba9927';

-- The direktion: besides Directeur, Vice Directeur, Ordförande, Casseur and Sekreterare (V1_5), these tasks
UPDATE task
SET board = 1
WHERE uuid IN ('c4d17867-4c7e-32ea-b664-1d18f2b7ff45', -- Directeursassistent
               '91fa0ceb-1bfd-34be-8eb7-1c8f313fb021', -- Festdirecteur
               'a8d0f418-285d-3303-a243-1c22a5a00e5d', -- PR-chef
               'aeb8f939-a351-3d4a-8f90-c5682a15e385', -- Produktionschef
               '0a2d8dde-2b15-3625-8398-85f9a6ac5c58', -- Konstnärlig ledare
               '5c8b05f6-9c9e-3246-9e75-e2c0b38b82f6'); -- Communicateur
