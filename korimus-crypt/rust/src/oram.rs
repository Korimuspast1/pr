//! Path ORAM для хранилища ключей: последовательность обращений к памяти
//! не выдаёт, какой ключ/ветка используется.
//!
//! Реализация настоящая (двоичное дерево, buckets на Z=4 блока, stash,
//! position map, переустановка листа на каждое обращение, eviction по пути),
//! но упрощённая: position map хранится в памяти процесса и нет рекурсии.
//! Для настоящей защиты от анализа ОЗУ нужна рекурсивная ORAM + oblivious
//! примитивы в железе/ОС, чего программа гарантировать не может.

use rand::rngs::ThreadRng;
use rand::Rng;

pub const BUCKET_SIZE: usize = 4;

#[derive(Clone, Debug)]
pub struct Block {
    pub id: usize,
    pub data: Vec<u8>,
}

pub struct PathOram {
    height: usize,
    block_size: usize,
    buckets: Vec<Vec<Option<Block>>>,
    position: Vec<usize>,
    stash: Vec<Block>,
    rng: ThreadRng,
}

impl PathOram {
    /// `blocks` — число записей (степень двойки), `block_size` — байт на запись.
    pub fn new(blocks: usize, block_size: usize) -> Result<Self, String> {
        if blocks < 2 || !blocks.is_power_of_two() {
            return Err("ORAM: число блоков должно быть степенью двойки >= 2".into());
        }
        let height = blocks.trailing_zeros() as usize;
        let nodes = 1usize << (height + 1);
        let mut rng = rand::thread_rng();
        let mut buckets = vec![vec![None; BUCKET_SIZE]; nodes];
        let mut position = Vec::with_capacity(blocks);
        let mut stash: Vec<Block> = Vec::new();
        for i in 0..blocks {
            let leaf = rng.gen_range(0..blocks);
            position.push(leaf);
            let node = (1usize << height) + leaf;
            let bucket = &mut buckets[node];
            let block = Block { id: i, data: vec![0u8; block_size] };
            if let Some(slot) = bucket.iter_mut().find(|s| s.is_none()) {
                *slot = Some(block);
            } else {
                // коллизия листа: блок обязан попасть в stash, иначе данные теряются
                stash.push(block);
            }
        }
        Ok(Self { height, block_size, buckets, position, stash, rng })
    }

    fn path_nodes(&self, leaf: usize) -> Vec<usize> {
        (0..=self.height).map(|level| (1usize << level) + (leaf >> (self.height - level))).collect()
    }

    /// Обращение к блоку: читает текущее значение, при необходимости пишет новое.
    pub fn access(&mut self, id: usize, write: Option<Vec<u8>>) -> Result<Vec<u8>, String> {
        if id >= self.position.len() {
            return Err("ORAM: нет такого блока".into());
        }
        let leaf = self.position[id];
        let path = self.path_nodes(leaf);

        // 1) читаем весь путь в stash
        for &node in &path {
            for slot in &mut self.buckets[node] {
                if let Some(b) = slot.take() {
                    self.stash.push(b);
                }
            }
        }

        // 2) находим блок
        let old = if let Some(pos) = self.stash.iter().position(|b| b.id == id) {
            self.stash.remove(pos).data
        } else {
            vec![0u8; self.block_size]
        };

        // 3) переустанавливаем лист (oblivious-перестановка)
        let new_leaf = self.rng.gen_range(0..self.position.len());
        self.position[id] = new_leaf;

        let mut data = write.unwrap_or_else(|| old.clone());
        data.resize(self.block_size, 0);
        self.stash.push(Block { id, data });

        // 4) выгружаем stash обратно вдоль прочитанного пути (от листьев к корню)
        for level in (0..=self.height).rev() {
            let node = (1usize << level) + (leaf >> (self.height - level));
            let mut slot = 0usize;
            let mut i = 0usize;
            while i < self.stash.len() && slot < BUCKET_SIZE {
                let blk_leaf = self.position[self.stash[i].id];
                let belongs = (blk_leaf >> (self.height - level)) == (leaf >> (self.height - level));
                if belongs {
                    let b = self.stash.remove(i);
                    self.buckets[node][slot] = Some(b);
                    slot += 1;
                } else {
                    i += 1;
                }
            }
        }
        Ok(old)
    }

    pub fn stash_size(&self) -> usize {
        self.stash.len()
    }

    pub fn leaf_of(&self, id: usize) -> usize {
        self.position[id]
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    #[test]
    fn oram_matches_plain_map() {
        let n = 32usize;
        let mut oram = PathOram::new(n, 16).unwrap();
        let mut plain: HashMap<usize, Vec<u8>> = (0..n).map(|i| (i, vec![0u8; 16])).collect();
        let mut rng = rand::thread_rng();
        let steps = if cfg!(miri) || cfg!(debug_assertions) { 60 } else { 300 };
        for step in 0..steps {
            let id = rng.gen_range(0..n);
            let expected_old = plain[&id].clone();
            let write = if step % 3 == 0 {
                let v: Vec<u8> = (0..16).map(|_| rng.gen::<u8>()).collect();
                plain.insert(id, v.clone());
                Some(v)
            } else {
                None
            };
            let got = oram.access(id, write).unwrap();
            // access возвращает СТАРОЕ значение — сравниваем с ним, а не с новым
            assert_eq!(&got[..], &expected_old[..], "шаг {step}: ORAM отдал неверные данные");
            assert!(oram.stash_size() < 200, "stash растёт без ограничения: {}", oram.stash_size());
        }
        // финальная сверка всех блоков
        for id in 0..n {
            assert_eq!(&oram.access(id, None).unwrap()[..], &plain[&id][..]);
        }
    }

    #[test]
    fn oram_remaps_leaf_each_access() {
        let mut oram = PathOram::new(16, 8).unwrap();
        let mut leaves = std::collections::HashSet::new();
        for _ in 0..20 {
            oram.access(3, None).unwrap();
            leaves.insert(oram.leaf_of(3));
        }
        assert!(leaves.len() > 1, "лист не меняется — паттерн доступа утекает");
    }
}
